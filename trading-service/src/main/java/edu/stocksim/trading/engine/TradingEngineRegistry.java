package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.shared.observer.BarObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * One {@link TradingEngine} per session, and the router between the consumers:
 * <ul>
 *   <li>{@code trading.session} → {@link #onSessionStarted}: create the session's engine.</li>
 *   <li>{@code trading.bars} (via BarFeed) → {@link #onBar}: route the bar to its engine.</li>
 *   <li>{@code trading.results} → {@link #onTradeResult}: route the result to its engine.</li>
 *   <li>{@code trading.failures} → {@link #onSessionFailed}: another service stopped a session.</li>
 * </ul>
 * A bar whose session is not known yet is held (unacked, so nothing else arrives) and
 * processed as soon as its {@code session.started} arrives.
 *
 * <p><b>Failures stop the session, loudly.</b> If a bar cannot be processed, a result cannot be
 * applied, the strategy is invalid, or {@code session.started} never arrives within
 * {@code orphanTimeout}, the session is <i>failed</i>: its engine is stopped (releasing any
 * held bar, so other sessions are never blocked), {@code session.failed} is published with
 * the reason (so the dashboard shows it), and its later bars are acked without processing.
 */
public class TradingEngineRegistry implements BarObserver {

    private static final Logger log = LoggerFactory.getLogger(TradingEngineRegistry.class);

    private final BarFeed feed;
    private final Supplier<TradingEngine> engineFactory;
    private final ScheduledExecutorService scheduler;
    private final Duration orphanTimeout;
    private final SessionFailureReporter reporter;

    private final Map<String, TradingEngine> engines = new ConcurrentHashMap<>();
    /** Failed sessions and why. */
    private final Map<String, String> failed = new ConcurrentHashMap<>();
    /** Bars held because their session is not known yet. At most one, with prefetch 1. */
    private final Map<String, PriceBar> pending = new ConcurrentHashMap<>();

    public TradingEngineRegistry(BarFeed feed, Supplier<TradingEngine> engineFactory,
                                 ScheduledExecutorService scheduler, Duration orphanTimeout,
                                 SessionFailureReporter reporter) {
        this.feed = feed;
        this.engineFactory = engineFactory;
        this.scheduler = scheduler;
        this.orphanTimeout = orphanTimeout;
        this.reporter = reporter;
        feed.subscribe(this);
        feed.onFailure((sessionId, e) -> fail(sessionId, SessionFailureReporter.describe("could not read a bar", e), e));
    }

    @RabbitListener(queues = RabbitTopology.Q_TRADING_SESSION)
    public void onSessionStarted(SessionConfig config) {
        String id = config.sessionId();
        TradingEngine engine;
        PriceBar waiting;
        synchronized (this) {
            if (engines.containsKey(id) || failed.containsKey(id)) {
                log.info("Session {} already known; ignoring repeated session.started", id);
                return;
            }
            engine = engineFactory.get();
            try {
                engine.onSessionStarted(config);
            } catch (RuntimeException e) {
                fail(id, SessionFailureReporter.describe("could not start the trading strategy", e), e);
                return;
            }
            engines.put(id, engine);
            waiting = pending.remove(id);
        }
        if (waiting != null) {
            log.info("Session {}: processing the bar that arrived before session.started", id);
            process(id, engine, waiting);   // the bar is still held; the engine finishes or keeps it held
        }
    }

    @Override
    public void onBar(String sessionId, PriceBar bar) {
        TradingEngine engine;
        synchronized (this) {
            engine = engines.get(sessionId);
            if (engine == null) {
                if (failed.containsKey(sessionId)) {
                    log.debug("Session {} has failed; acking bar {} {} without processing", sessionId,
                            bar.ticker(), bar.time());
                    return;   // not held -> BarFeed acks it
                }
                log.info("Session {} not started yet; holding bar {} {}", sessionId, bar.ticker(), bar.time());
                feed.hold();
                pending.put(sessionId, bar);
                scheduler.schedule(() -> {
                    try {
                        failIfStillPending(sessionId, bar);
                    } catch (RuntimeException e) {
                        log.error("Orphan check for session {} failed", sessionId, e);
                    }
                }, orphanTimeout.toMillis(), TimeUnit.MILLISECONDS);
                return;
            }
        }
        process(sessionId, engine, bar);
    }

    private void process(String sessionId, TradingEngine engine, PriceBar bar) {
        try {
            engine.onBar(bar);
        } catch (RuntimeException e) {
            fail(sessionId, SessionFailureReporter.describe(
                    "could not process the " + bar.ticker() + " bar at " + bar.time(), e), e);
        }
    }

    @RabbitListener(queues = RabbitTopology.Q_TRADING_RESULTS)
    public void onTradeResult(Trade trade) {
        TradingEngine engine = engines.get(trade.sessionId());
        if (engine == null) {
            if (failed.containsKey(trade.sessionId())) {
                log.debug("Result {} for failed session {}; ignoring", trade.orderId(), trade.sessionId());
            } else {
                log.warn("Result {} for unknown session {}; ignoring", trade.orderId(), trade.sessionId());
            }
            return;
        }
        try {
            engine.onTradeResult(trade);
        } catch (RuntimeException e) {
            fail(trade.sessionId(), SessionFailureReporter.describe(
                    "could not apply the result of order " + trade.orderId(), e), e);
        }
    }

    /** Another service (or this one) failed the session: stop it here too, without re-publishing. */
    @RabbitListener(queues = RabbitTopology.Q_TRADING_FAILURES)
    public void onSessionFailed(SessionFailedMessage msg) {
        if (stopSession(msg.sessionId(), msg.service() + ": " + msg.reason())) {
            log.error("Session {} stopped because {} failed: {}", msg.sessionId(), msg.service(), msg.reason());
        }
    }

    synchronized void failIfStillPending(String sessionId, PriceBar bar) {
        if (pending.get(sessionId) == bar) {
            fail(sessionId, "the Trading Service never received session.started within " + orphanTimeout
                    + " (was the session started before the service restarted?)", null);
        }
    }

    /** Fails the session here and tells every other service. Safe to call more than once. */
    void fail(String sessionId, String reason, Throwable cause) {
        if (stopSession(sessionId, reason)) {
            reporter.report(sessionId, reason, cause);
        }
    }

    /**
     * Marks the session failed, stops its engine and releases any bar held for it.
     * @return false if it had already failed.
     */
    private boolean stopSession(String sessionId, String reason) {
        TradingEngine engine;
        PriceBar held;
        synchronized (this) {
            if (failed.putIfAbsent(sessionId, reason) != null) {
                return false;
            }
            engine = engines.remove(sessionId);
            held = pending.remove(sessionId);
        }
        try {
            if (engine != null) {
                engine.stop();
            }
        } finally {
            if (held != null) {
                feed.release();
            }
        }
        return true;
    }

    public TradingEngine engine(String sessionId) {
        return engines.get(sessionId);
    }

    /** Why the session failed, or null if it has not. */
    public String failureOf(String sessionId) {
        return failed.get(sessionId);
    }
}
