package edu.stocksim.marketdata.publish;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * On {@code session.started}, publishes the session's bars to {@code market.bars} for
 * EVERY ticker in the session, as {@link BarMessage}s.
 * <ul>
 *   <li>Historical: fetches all tickers, merges them and publishes in (time, ticker) order.
 *       The queue is the clock, so the Trading Service never sees a later bar early.</li>
 *   <li>Live: polls the API and publishes each bar it has not sent before.</li>
 * </ul>
 * Errors stop the session loudly ({@code session.failed}) instead of being skipped:
 * a ticker whose bars cannot be fetched, a range with no bars at all, or
 * {@value #MAX_LIVE_FAILURES} live polls in a row that fail. A {@code session.failed} from
 * any service stops this session's replay or live stream.
 */
public class MarketDataPublisher {

    private static final Logger log = LoggerFactory.getLogger(MarketDataPublisher.class);

    /** Bars are published in time order; ties (same time) by ticker, for a stable order. */
    static final Comparator<PriceBar> BAR_ORDER =
            Comparator.comparing(PriceBar::time).thenComparing(PriceBar::ticker);

    /** Live polling never waits longer than this, so a new daily/hourly bar is seen quickly. */
    static final Duration MAX_POLL_PERIOD = Duration.ofMinutes(1);

    /** Consecutive failed live polls that fail the session (one blip is retried). */
    static final int MAX_LIVE_FAILURES = 3;

    private final Map<TradingMode, MarketDataSource> sources;
    private final MessagePublisher publisher;
    private final Executor replayExecutor;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final SessionFailureReporter reporter;

    /** Session ids already started, so a redelivered session.started is ignored. */
    private final Set<String> started = ConcurrentHashMap.newKeySet();
    private final Map<String, ScheduledFuture<?>> liveSessions = new ConcurrentHashMap<>();
    /** Sessions that failed anywhere: nothing more is published for them. */
    private final Set<String> failed = ConcurrentHashMap.newKeySet();

    public MarketDataPublisher(Map<TradingMode, MarketDataSource> sources, MessagePublisher publisher,
                               Executor replayExecutor, ScheduledExecutorService scheduler, Clock clock,
                               SessionFailureReporter reporter) {
        this.sources = new EnumMap<>(sources);
        this.publisher = publisher;
        this.replayExecutor = replayExecutor;
        this.scheduler = scheduler;
        this.clock = clock;
        this.reporter = reporter;
    }

    @RabbitListener(queues = RabbitTopology.Q_MD_SESSION)
    public void onSessionStarted(SessionConfig config) {
        if (!started.add(config.sessionId())) {
            log.info("Session {} already started; ignoring redelivery", config.sessionId());
            return;
        }
        log.info("Session {} started: {} {} {} {}", config.sessionId(), config.mode(),
                config.interval().code(), config.tickers(), config.intent());
        if (config.mode() == TradingMode.HISTORICAL) {
            replayExecutor.execute(() -> replay(config));
        } else {
            streamLive(config);
        }
    }

    /** A session failed somewhere: stop publishing its bars. */
    @RabbitListener(queues = RabbitTopology.Q_MD_FAILURES)
    public void onSessionFailed(SessionFailedMessage msg) {
        if (failed.add(msg.sessionId())) {
            log.error("Session {} stopped because {} failed: {}", msg.sessionId(), msg.service(), msg.reason());
        }
        stopLive(msg.sessionId());
    }

    /**
     * Historical: every ticker's bars for the range, merged into one time-ordered stream.
     * If any ticker cannot be fetched, or the range has no bars at all, the session fails
     * and nothing is published. Never throws (it runs on an executor nobody watches).
     */
    void replay(SessionConfig config) {
        String id = config.sessionId();
        try {
            MarketDataSource source = sources.get(TradingMode.HISTORICAL);
            List<PriceBar> all = new ArrayList<>();
            List<String> empty = new ArrayList<>();
            for (String ticker : config.tickers()) {
                List<PriceBar> bars;
                try {
                    bars = source.getBars(ticker, config.interval(), config.startDate(), config.endDate());
                } catch (RuntimeException e) {
                    fail(id, SessionFailureReporter.describe("could not fetch " + ticker + " "
                            + config.interval().code() + " bars", e), e);
                    return;
                }
                if (bars.isEmpty()) {
                    empty.add(ticker);
                }
                all.addAll(bars);
            }
            if (all.isEmpty()) {
                fail(id, "no " + config.interval().code() + " market data for " + config.tickers() + " between "
                        + config.startDate() + " and " + config.endDate(), null);
                return;
            }
            if (!empty.isEmpty()) {
                log.warn("Session {}: no {} bars for {} in this range; replaying the other tickers",
                        id, config.interval().code(), empty);
            }
            all.sort(BAR_ORDER);
            int sent = 0;
            for (PriceBar bar : all) {
                if (failed.contains(id)) {
                    log.info("Session {}: failed; replay stopped after {} of {} bars", id, sent, all.size());
                    return;
                }
                publisher.publish(RabbitTopology.MARKET_BARS, new BarMessage(id, bar));
                sent++;
            }
            log.info("Session {}: replayed {} bars", id, sent);
        } catch (RuntimeException e) {
            fail(id, SessionFailureReporter.describe("historical replay failed", e), e);
        }
    }

    private void fail(String sessionId, String reason, Throwable cause) {
        if (failed.add(sessionId)) {
            stopLive(sessionId);
            reporter.report(sessionId, reason, cause);
        }
    }

    /** Live: poll once now, then every min(interval, 1 minute) until the end date (if any). */
    void streamLive(SessionConfig config) {
        Duration period = config.interval().duration().compareTo(MAX_POLL_PERIOD) < 0
                ? config.interval().duration()
                : MAX_POLL_PERIOD;
        liveSessions.put(config.sessionId(),
                scheduler.scheduleAtFixedRate(liveTask(config), 0, period.toMillis(), TimeUnit.MILLISECONDS));
    }

    /**
     * One live poll per run. A failed poll is logged at ERROR and retried next period;
     * {@value #MAX_LIVE_FAILURES} in a row fail the session. Never throws (a throwing
     * scheduled task would silently stop being run).
     */
    Runnable liveTask(SessionConfig config) {
        Map<String, Instant> lastSent = new ConcurrentHashMap<>();
        int[] failuresInARow = {0};
        return () -> {
            try {
                if (failed.contains(config.sessionId())) {
                    stopLive(config.sessionId());
                    return;
                }
                if (config.endDate() != null && clock.instant().isAfter(config.endDate())) {
                    stopLive(config.sessionId());
                    return;
                }
                pollOnce(config, lastSent);
                failuresInARow[0] = 0;
            } catch (RuntimeException e) {
                failuresInARow[0]++;
                if (failuresInARow[0] >= MAX_LIVE_FAILURES) {
                    fail(config.sessionId(), SessionFailureReporter.describe("live data failed "
                            + failuresInARow[0] + " polls in a row", e), e);
                } else {
                    log.error("Session {}: live poll failed ({} in a row; the session fails at {}); retrying",
                            config.sessionId(), failuresInARow[0], MAX_LIVE_FAILURES, e);
                }
            }
        };
    }

    /** Publishes each ticker's latest bar if it is newer than the last one sent. */
    int pollOnce(SessionConfig config, Map<String, Instant> lastSent) {
        MarketDataSource source = sources.get(TradingMode.LIVE);
        List<PriceBar> fresh = new ArrayList<>();
        for (String ticker : config.tickers()) {
            PriceBar bar = source.getLatest(ticker, config.interval());
            Instant previous = lastSent.get(ticker);
            if (bar != null && (previous == null || bar.time().isAfter(previous))) {
                fresh.add(bar);
            }
        }
        fresh.sort(BAR_ORDER);
        for (PriceBar bar : fresh) {
            publisher.publish(RabbitTopology.MARKET_BARS, new BarMessage(config.sessionId(), bar));
            lastSent.put(bar.ticker(), bar.time());
        }
        return fresh.size();
    }

    public boolean hasFailed(String sessionId) {
        return failed.contains(sessionId);
    }

    void stopLive(String sessionId) {
        ScheduledFuture<?> f = liveSessions.remove(sessionId);
        if (f != null) {
            f.cancel(false);
            log.info("Session {}: live stream ended", sessionId);
        }
    }
}
