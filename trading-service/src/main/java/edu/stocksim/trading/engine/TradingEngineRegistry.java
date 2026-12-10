package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.shared.observer.BarObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * One {@link TradingEngine} per session, and the router between the three consumers:
 * <ul>
 *   <li>{@code trading.session} → {@link #onSessionStarted}: create the session's engine.</li>
 *   <li>{@code trading.bars} (via BarFeed) → {@link #onBar}: route the bar to its engine.</li>
 *   <li>{@code trading.results} → {@link #onTradeResult}: route the result to its engine.</li>
 * </ul>
 * A bar whose session is not known yet is held (unacked, so nothing else arrives) and
 * processed as soon as its {@code session.started} arrives. If that never happens within
 * {@code orphanTimeout} (e.g. the session was started before this service restarted), the
 * session is abandoned: its bars are acked and skipped, so they cannot block other sessions.
 * A session whose strategy is invalid is abandoned the same way.
 */
public class TradingEngineRegistry implements BarObserver {

    private static final Logger log = LoggerFactory.getLogger(TradingEngineRegistry.class);

    private final BarFeed feed;
    private final Supplier<TradingEngine> engineFactory;
    private final ScheduledExecutorService scheduler;
    private final Duration orphanTimeout;

    private final Map<String, TradingEngine> engines = new ConcurrentHashMap<>();
    private final Set<String> abandoned = ConcurrentHashMap.newKeySet();
    /** Bars held because their session is not known yet. At most one, with prefetch 1. */
    private final Map<String, PriceBar> pending = new ConcurrentHashMap<>();

    public TradingEngineRegistry(BarFeed feed, Supplier<TradingEngine> engineFactory,
                                 ScheduledExecutorService scheduler, Duration orphanTimeout) {
        this.feed = feed;
        this.engineFactory = engineFactory;
        this.scheduler = scheduler;
        this.orphanTimeout = orphanTimeout;
        feed.subscribe(this);
    }

    @RabbitListener(queues = RabbitTopology.Q_TRADING_SESSION)
    public void onSessionStarted(SessionConfig config) {
        String id = config.sessionId();
        TradingEngine engine;
        PriceBar waiting;
        synchronized (this) {
            if (engines.containsKey(id) || abandoned.contains(id)) {
                log.info("Session {} already known; ignoring repeated session.started", id);
                return;
            }
            engine = engineFactory.get();
            try {
                engine.onSessionStarted(config);
            } catch (RuntimeException e) {
                log.error("Session {} cannot run ({}); its bars will be skipped", id, e.getMessage());
                abandoned.add(id);
                if (pending.remove(id) != null) {
                    feed.release();
                }
                return;
            }
            engines.put(id, engine);
            waiting = pending.remove(id);
        }
        if (waiting != null) {
            log.info("Session {}: processing the bar that arrived before session.started", id);
            engine.onBar(waiting);   // the bar is still held; the engine finishes or keeps it held
        }
    }

    @Override
    public void onBar(String sessionId, PriceBar bar) {
        TradingEngine engine;
        synchronized (this) {
            engine = engines.get(sessionId);
            if (engine == null) {
                if (abandoned.contains(sessionId)) {
                    log.debug("Session {} abandoned; skipping bar", sessionId);
                    return;   // not held -> BarFeed acks it
                }
                log.info("Session {} not started yet; holding bar {} {}", sessionId, bar.ticker(), bar.time());
                feed.hold();
                pending.put(sessionId, bar);
                scheduler.schedule(() -> abandonIfStillPending(sessionId, bar),
                        orphanTimeout.toMillis(), TimeUnit.MILLISECONDS);
                return;
            }
        }
        engine.onBar(bar);
    }

    @RabbitListener(queues = RabbitTopology.Q_TRADING_RESULTS)
    public void onTradeResult(Trade trade) {
        TradingEngine engine = engines.get(trade.sessionId());
        if (engine == null) {
            log.debug("Result for unknown session {}; ignoring", trade.sessionId());
            return;
        }
        engine.onTradeResult(trade);
    }

    synchronized void abandonIfStillPending(String sessionId, PriceBar bar) {
        if (pending.remove(sessionId, bar)) {
            log.warn("Session {}: no session.started within {}; skipping its bars", sessionId, orphanTimeout);
            abandoned.add(sessionId);
            feed.release();
        }
    }

    public TradingEngine engine(String sessionId) {
        return engines.get(sessionId);
    }

    public boolean isAbandoned(String sessionId) {
        return abandoned.contains(sessionId);
    }
}
