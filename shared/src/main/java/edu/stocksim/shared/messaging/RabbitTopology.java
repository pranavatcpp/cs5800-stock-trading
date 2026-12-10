package edu.stocksim.shared.messaging;

/**
 * Names for the one topic exchange, its routing keys and every service's queues.
 * Each consumer has its own durable queue (architecture.md, "RabbitMQ messages").
 */
public final class RabbitTopology {

    public static final String EXCHANGE = "trading";

    // Routing keys
    public static final String SESSION_STARTED = "session.started";
    public static final String MARKET_BARS = "market.bars";
    public static final String SCREENING_CANDIDATES = "screening.candidates";
    public static final String TRADE_ORDERS = "trade.orders";
    public static final String PRICE_PROCESSED = "price.processed";
    public static final String TRADE_RESULT = "trade.result";
    /** Any service, when a session hits an error it cannot recover from. Every service listens. */
    public static final String SESSION_FAILED = "session.failed";

    // Queues (owner.purpose)
    /** Market Data, bound to session.started. */
    public static final String Q_MD_SESSION = "md.session";
    /** Trading, bound to session.started. */
    public static final String Q_TRADING_SESSION = "trading.session";
    /** Trading, bound to market.bars. Prefetch 1, manual ack. */
    public static final String Q_TRADING_BARS = "trading.bars";
    /** Trading, bound to trade.result. Separate consumer, never blocked by a held bar. */
    public static final String Q_TRADING_RESULTS = "trading.results";
    /** API &amp; Portfolio, bound to BOTH trade.orders and price.processed (keeps their order). */
    public static final String Q_PORTFOLIO_ORDERS = "portfolio.orders";
    /** API &amp; Portfolio, bound to screening.candidates. */
    public static final String Q_PORTFOLIO_CANDIDATES = "portfolio.candidates";
    /** Market Data, bound to session.failed: stop publishing the session's bars. */
    public static final String Q_MD_FAILURES = "md.failures";
    /** Trading, bound to session.failed: drop the engine and release a held bar. */
    public static final String Q_TRADING_FAILURES = "trading.failures";
    /** API &amp; Portfolio, bound to session.failed: mark the session FAILED for the dashboard. */
    public static final String Q_PORTFOLIO_FAILURES = "portfolio.failures";

    private RabbitTopology() {
    }
}
