package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Signal;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.shared.observer.BarObserver;
import edu.stocksim.trading.screening.ScreenerFactory;
import edu.stocksim.trading.screening.StockScreener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OBSERVER of bars, for ONE session. Decides on each bar and waits for trade results.
 *
 * <p>onBar: add to history → rescreen every N bars (publish screening.candidates) → evaluate
 * ONLY this bar's stock: owned → sell rule (even if no longer a candidate); not owned and a
 * candidate → buy rule; otherwise nothing.
 * <ul>
 *   <li>BUY/SELL: add the order id to awaitingResults, THEN feed.hold(), THEN publish
 *       trade.orders, so a fast trade.result always finds its id.</li>
 *   <li>HOLD: finishBar() at once.</li>
 * </ul>
 * onTradeResult (own queue and thread): ignore unknown ids; update cash and positions; when
 * no ids are left → finishBar(). finishBar(): publish price.processed → feed.release().
 *
 * <p>The bar thread and the result thread both change this object's state, so the three
 * entry points are synchronized. Lock order is always engine → feed; BarFeed never calls
 * observers while holding its own lock, so this cannot deadlock.
 *
 * <p>Errors are never swallowed: any failure (a strategy that throws, an order that cannot be
 * sent, a price that cannot be published) first stops this engine, which releases a bar it
 * still holds (so nothing is stuck), and then propagates to the registry, which fails the
 * whole session. Stopping before releasing means no later bar can slip in meanwhile.
 */
public class TradingEngine implements BarObserver {

    private static final Logger log = LoggerFactory.getLogger(TradingEngine.class);

    private final BarFeed feed;
    private final MessagePublisher publisher;
    private final ScreenerFactory screenerFactory;
    private final StrategyFactory strategyFactory;
    private final double buyFraction;
    private final int rescreenEvery;

    private SessionConfig config;
    private StockScreener screener;
    private TradingStrategy strategy;
    private final PriceHistory history = new PriceHistory();
    private Set<String> candidates = Set.of();
    private double cash;
    private final Map<String, Integer> positions = new HashMap<>();
    private final Set<String> awaitingResults = new LinkedHashSet<>();
    private PriceBar currentBar;
    private long barsSeen;
    /** True from feed.hold() until this engine releases the bar (or is stopped). */
    private boolean barHeld;
    /** Set once the session has failed: every later bar and result is ignored. */
    private boolean stopped;

    public TradingEngine(BarFeed feed, MessagePublisher publisher, ScreenerFactory screenerFactory,
                         StrategyFactory strategyFactory, double buyFraction, int rescreenEvery) {
        if (buyFraction <= 0 || buyFraction > 1 || rescreenEvery < 1) {
            throw new IllegalArgumentException("need 0 < buyFraction <= 1 and rescreenEvery >= 1");
        }
        this.feed = feed;
        this.publisher = publisher;
        this.screenerFactory = screenerFactory;
        this.strategyFactory = strategyFactory;
        this.buyFraction = buyFraction;
        this.rescreenEvery = rescreenEvery;
    }

    /** Picks the screener for the intent and builds the strategy. Throws if the strategy is invalid. */
    public synchronized void onSessionStarted(SessionConfig config) {
        this.screener = screenerFactory.forIntent(config.intent());
        this.strategy = strategyFactory.create(config.strategyName(), config.intent(), config.rules());
        this.config = config;
        this.cash = config.startingBalance();
        log.info("Session {}: {} screener, strategy {}", config.sessionId(),
                screener.getClass().getSimpleName(), strategy);
    }

    @Override
    public void onBar(String sessionId, PriceBar bar) {
        onBar(bar);
    }

    public synchronized void onBar(PriceBar bar) {
        if (stopped) {
            return;   // not held, so BarFeed acks it
        }
        try {
            handleBar(bar);
        } catch (RuntimeException e) {
            stop();   // stopped BEFORE the bar is released, so no later bar gets in
            throw e;
        }
    }

    private void handleBar(PriceBar bar) {
        if (config == null) {
            throw new IllegalStateException("bar before onSessionStarted");
        }
        if (!awaitingResults.isEmpty()) {
            // Cannot happen with prefetch 1: the previous bar is still unacked.
            log.warn("Session {}: bar {} arrived while waiting for {}", config.sessionId(), bar, awaitingResults);
        }
        if (!history.add(bar)) {
            // Not newer than this ticker's last bar: skip it. No price.processed, so Portfolio's
            // price never moves backwards; not held, so BarFeed acks it as soon as we return.
            log.info("Session {}: ignoring repeated/older bar {} {}", config.sessionId(), bar.ticker(), bar.time());
            return;
        }
        currentBar = bar;
        if (++barsSeen % rescreenEvery == 0 || barsSeen == 1) {
            rescreen();
        }

        Signal signal = evaluate(bar);
        int qty = sizeOrder(signal, bar.ticker(), bar.close());
        if (qty > 0) {
            sendOrder(signal == Signal.BUY ? OrderSide.BUY : OrderSide.SELL, bar.ticker(), qty, bar.close());
        }
        if (awaitingResults.isEmpty()) {
            finishBar();
        }
    }

    public synchronized void onTradeResult(Trade trade) {
        if (stopped) {
            return;
        }
        try {
            handleResult(trade);
        } catch (RuntimeException e) {
            stop();   // stopped BEFORE the bar is released, so no later bar gets in
            throw e;
        }
    }

    private void handleResult(Trade trade) {
        if (!awaitingResults.remove(trade.orderId())) {
            log.debug("Session {}: ignoring result for unknown order {}", trade.sessionId(), trade.orderId());
            return;
        }
        cash = trade.cashAfter();
        if (trade.status() == TradeStatus.FILLED) {
            int delta = trade.side() == OrderSide.BUY ? trade.quantity() : -trade.quantity();
            int qty = positions.getOrDefault(trade.ticker(), 0) + delta;
            if (qty > 0) {
                positions.put(trade.ticker(), qty);
            } else {
                positions.remove(trade.ticker());
            }
        } else {
            log.info("Session {}: order {} rejected", trade.sessionId(), trade.orderId());
        }
        if (awaitingResults.isEmpty()) {
            finishBar();
        }
    }

    private void rescreen() {
        List<StockCandidate> ranked = screener.screen(history.all());
        Set<String> tickers = new LinkedHashSet<>();
        ranked.forEach(c -> tickers.add(c.ticker()));
        candidates = tickers;
        publisher.publish(RabbitTopology.SCREENING_CANDIDATES,
                new CandidatesMessage(config.sessionId(), currentBar.time(), ranked));
    }

    /** Only this bar's stock. Screening decides buys only; owned stocks always get a sell check. */
    private Signal evaluate(PriceBar bar) {
        int owned = positions.getOrDefault(bar.ticker(), 0);
        if (owned == 0 && !candidates.contains(bar.ticker())) {
            return Signal.HOLD;
        }
        MarketContext ctx = new MarketContext(bar.ticker(), history.get(bar.ticker()), owned);
        return strategy.decide(ctx);
    }

    /** BUY = buyFraction × cash / price (whole shares); SELL = the whole position. */
    private int sizeOrder(Signal signal, String ticker, double price) {
        return switch (signal) {
            case BUY -> price > 0 ? (int) Math.floor(buyFraction * cash / price) : 0;
            case SELL -> positions.getOrDefault(ticker, 0);
            case HOLD -> 0;
        };
    }

    /** If the order cannot be published, the exception propagates and the session fails. */
    private void sendOrder(OrderSide side, String ticker, int qty, double price) {
        String orderId = OrderMessage.orderId(config.sessionId(), ticker, currentBar.time(), side);
        awaitingResults.add(orderId);
        feed.hold();
        barHeld = true;
        publisher.publish(RabbitTopology.TRADE_ORDERS,
                new OrderMessage(orderId, config.sessionId(), side, ticker, qty, price, currentBar.time()));
    }

    /**
     * Publishes price.processed, then releases the bar. If the publish fails, the bar is NOT
     * released here: the entry point stops the engine first and stop() releases it, so the
     * next bar can only arrive once this engine is already stopped.
     */
    private void finishBar() {
        publisher.publish(RabbitTopology.PRICE_PROCESSED, new PriceProcessedMessage(
                config.sessionId(), currentBar.ticker(), currentBar.time(), currentBar.close()));
        releaseBar();
    }

    private void releaseBar() {
        feed.release();
        barHeld = false;
    }

    /**
     * The session failed: ignore everything from now on and release a bar this engine still
     * holds while it waits for results. Safe to call more than once and from any thread.
     */
    public synchronized void stop() {
        stopped = true;
        awaitingResults.clear();
        if (barHeld) {
            releaseBar();
        }
    }

    public synchronized boolean isStopped() {
        return stopped;
    }

    // ----- read-only views, for tests and logging -----

    public synchronized double cash() {
        return cash;
    }

    public synchronized Map<String, Integer> positions() {
        return Map.copyOf(positions);
    }

    public synchronized Set<String> candidates() {
        return Set.copyOf(candidates);
    }

    public synchronized Set<String> awaitingResults() {
        return Set.copyOf(awaitingResults);
    }

    public synchronized List<PriceBar> history(String ticker) {
        return List.copyOf(history.get(ticker));
    }
}
