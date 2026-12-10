package edu.stocksim.acceptance;

import edu.stocksim.marketdata.publish.MarketDataPublisher;
import edu.stocksim.marketdata.source.FixtureStockApiClient;
import edu.stocksim.marketdata.source.HistoricalDataAdapter;
import edu.stocksim.marketdata.source.LiveDataAdapter;
import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.marketdata.web.CapabilitiesController;
import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.portfolio.order.OrderExecutor;
import edu.stocksim.portfolio.order.TradeLogger;
import edu.stocksim.portfolio.order.TradeResultPublisher;
import edu.stocksim.portfolio.session.CandidateStore;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.session.SessionFailures;
import edu.stocksim.portfolio.session.SessionService;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.portfolio.testing.InMemoryTradeRepository;
import edu.stocksim.portfolio.web.ApiErrors;
import edu.stocksim.portfolio.web.SessionController;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.failure.FailSessionRecoverer;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.trading.engine.StrategyFactory;
import edu.stocksim.trading.engine.TradingEngine;
import edu.stocksim.trading.engine.TradingEngineRegistry;
import edu.stocksim.trading.rules.RuleFactory;
import edu.stocksim.trading.screening.ScreenerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * All three services, wired exactly as their Spring configs wire them, with the real classes.
 * Only the infrastructure is swapped: {@link InMemoryBroker} for RabbitMQ, in-memory
 * repositories for PostgreSQL, the fixture API for Alpaca, and a direct call for the one
 * internal REST hop (API &amp; Portfolio → Market Data). The dashboard's REST API is driven
 * through MockMvc. Each service has its own failure reporter and listener recoverer, as in
 * its Spring config.
 */
public class TradingSystem implements AutoCloseable {

    public static final double BUY_FRACTION = 0.2;
    public static final int RESCREEN_EVERY = 5;

    public final InMemoryBroker broker = new InMemoryBroker();
    final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    // Market Data Service
    final SessionFailureReporter marketDataFailures = new SessionFailureReporter(broker, "market-data-service");
    public final FixtureStockApiClient api = new FixtureStockApiClient();
    public final Map<TradingMode, MarketDataSource> sources = Map.of(
            TradingMode.HISTORICAL, new HistoricalDataAdapter(api),
            TradingMode.LIVE, new LiveDataAdapter(api));
    final CapabilitiesController capabilities = new CapabilitiesController(sources);
    final MarketDataPublisher marketData = new MarketDataPublisher(sources, broker, Runnable::run, scheduler,
            Clock.systemUTC(), marketDataFailures);

    // Trading Service
    final SessionFailureReporter tradingFailures = new SessionFailureReporter(broker, "trading-service");
    public final BarFeed feed = new BarFeed();
    public final TradingEngineRegistry registry;

    // API & Portfolio Service
    /** The database; set {@code ordersFail} to make saving a portfolio fail, as if it were down. */
    public final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository() {
        @Override
        public void save(edu.stocksim.portfolio.domain.Portfolio p) {
            if (ordersFail) {
                throw new DataAccessResourceFailureException("connection to the database was lost");
            }
            super.save(p);
        }
    };
    public volatile boolean ordersFail;
    public final InMemoryTradeRepository trades = new InMemoryTradeRepository();
    public final PerformanceTracker performance = new PerformanceTracker(portfolios);
    public final CandidateStore candidates = new CandidateStore();
    public final OrderExecutor executor = new OrderExecutor(portfolios, trades, performance,
            TransactionOperations.withoutTransaction());
    final MarketDataClient marketDataClient = new MarketDataClient(null) {
        @Override
        public SupportCheck check(BarInterval interval, Instant from, Instant to, TradingMode mode) {
            return capabilities.check(interval.code(), from == null ? null : from.toString(),
                    to == null ? null : to.toString(), mode.name());
        }
    };
    public final SessionFailures sessionFailures = new SessionFailures(portfolios,
            TransactionOperations.withoutTransaction());
    final SessionFailureReporter portfolioFailures = new SessionFailureReporter(broker, "api-portfolio-service",
            Clock.systemUTC(), sessionFailures::record);
    final SessionService sessions = new SessionService(portfolios, marketDataClient, broker,
            TransactionOperations.withoutTransaction(), portfolioFailures);
    public final MockMvc rest = MockMvcBuilders
            .standaloneSetup(new SessionController(sessions, portfolios, candidates, performance, trades))
            .setControllerAdvice(new ApiErrors())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Json.mapper()))
            .build();

    public TradingSystem() {
        this(new StrategyFactory(new RuleFactory()));
    }

    /** With a custom strategy factory, e.g. one whose strategy throws. */
    public TradingSystem(StrategyFactory strategies) {
        registry = new TradingEngineRegistry(feed,
                () -> new TradingEngine(feed, broker, new ScreenerFactory(), strategies, BUY_FRACTION, RESCREEN_EVERY),
                scheduler, Duration.ofMinutes(1), tradingFailures);
        executor.addObserver(new TradeResultPublisher(broker));
        executor.addObserver(new TradeLogger());

        FailSessionRecoverer md = new FailSessionRecoverer(marketDataFailures);
        FailSessionRecoverer trading = new FailSessionRecoverer(tradingFailures);
        FailSessionRecoverer portfolio = new FailSessionRecoverer(portfolioFailures);

        broker.consume(RabbitTopology.Q_MD_SESSION, m -> marketData.onSessionStarted(Json.read(m.getBody(), SessionConfig.class)), md);
        broker.consume(RabbitTopology.Q_MD_FAILURES, m -> marketData.onSessionFailed(Json.read(m.getBody(), SessionFailedMessage.class)), md);
        broker.consume(RabbitTopology.Q_TRADING_SESSION, m -> registry.onSessionStarted(Json.read(m.getBody(), SessionConfig.class)), trading);
        broker.consumeBars(feed);
        broker.consume(RabbitTopology.Q_TRADING_RESULTS, m -> registry.onTradeResult(Json.read(m.getBody(), Trade.class)), trading);
        broker.consume(RabbitTopology.Q_TRADING_FAILURES, m -> registry.onSessionFailed(Json.read(m.getBody(), SessionFailedMessage.class)), trading);
        broker.consume(RabbitTopology.Q_PORTFOLIO_ORDERS, executor::onMessage, portfolio);
        broker.consume(RabbitTopology.Q_PORTFOLIO_CANDIDATES, m -> candidates.onMessage(Json.read(m.getBody(), CandidatesMessage.class)), portfolio);
        broker.consume(RabbitTopology.Q_PORTFOLIO_FAILURES, m -> sessionFailures.onSessionFailed(Json.read(m.getBody(), SessionFailedMessage.class)), portfolio);
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
