package edu.stocksim.marketdata.publish;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.BarMessage;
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
 */
public class MarketDataPublisher {

    private static final Logger log = LoggerFactory.getLogger(MarketDataPublisher.class);

    /** Bars are published in time order; ties (same time) by ticker, for a stable order. */
    static final Comparator<PriceBar> BAR_ORDER =
            Comparator.comparing(PriceBar::time).thenComparing(PriceBar::ticker);

    /** Live polling never waits longer than this, so a new daily/hourly bar is seen quickly. */
    static final Duration MAX_POLL_PERIOD = Duration.ofMinutes(1);

    private final Map<TradingMode, MarketDataSource> sources;
    private final MessagePublisher publisher;
    private final Executor replayExecutor;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;

    /** Session ids already started, so a redelivered session.started is ignored. */
    private final Set<String> started = ConcurrentHashMap.newKeySet();
    private final Map<String, ScheduledFuture<?>> liveSessions = new ConcurrentHashMap<>();

    public MarketDataPublisher(Map<TradingMode, MarketDataSource> sources, MessagePublisher publisher,
                               Executor replayExecutor, ScheduledExecutorService scheduler, Clock clock) {
        this.sources = new EnumMap<>(sources);
        this.publisher = publisher;
        this.replayExecutor = replayExecutor;
        this.scheduler = scheduler;
        this.clock = clock;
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

    /** Historical: every ticker's bars for the range, merged into one time-ordered stream. */
    void replay(SessionConfig config) {
        MarketDataSource source = sources.get(TradingMode.HISTORICAL);
        List<PriceBar> all = new ArrayList<>();
        for (String ticker : config.tickers()) {
            try {
                all.addAll(source.getBars(ticker, config.interval(), config.startDate(), config.endDate()));
            } catch (RuntimeException e) {
                log.error("Session {}: could not fetch {} bars; skipping it",
                        config.sessionId(), ticker, e);
            }
        }
        all.sort(BAR_ORDER);
        for (PriceBar bar : all) {
            publisher.publish(RabbitTopology.MARKET_BARS, new BarMessage(config.sessionId(), bar));
        }
        log.info("Session {}: replayed {} bars", config.sessionId(), all.size());
    }

    /** Live: poll once now, then every min(interval, 1 minute) until the end date (if any). */
    void streamLive(SessionConfig config) {
        Map<String, Instant> lastSent = new ConcurrentHashMap<>();
        Duration period = config.interval().duration().compareTo(MAX_POLL_PERIOD) < 0
                ? config.interval().duration()
                : MAX_POLL_PERIOD;
        Runnable task = () -> {
            try {
                if (config.endDate() != null && clock.instant().isAfter(config.endDate())) {
                    stopLive(config.sessionId());
                    return;
                }
                pollOnce(config, lastSent);
            } catch (RuntimeException e) {
                log.warn("Session {}: live poll failed; retrying next period", config.sessionId(), e);
            }
        };
        liveSessions.put(config.sessionId(),
                scheduler.scheduleAtFixedRate(task, 0, period.toMillis(), TimeUnit.MILLISECONDS));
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

    void stopLive(String sessionId) {
        ScheduledFuture<?> f = liveSessions.remove(sessionId);
        if (f != null) {
            f.cancel(false);
            log.info("Session {}: live stream ended", sessionId);
        }
    }
}
