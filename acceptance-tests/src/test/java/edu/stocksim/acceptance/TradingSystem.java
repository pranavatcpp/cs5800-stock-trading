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
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.trading.engine.StrategyFactory;
import edu.stocksim.trading.engine.TradingEngine;
import edu.stocksim.trading.engine.TradingEngineRegistry;
import edu.stocksim.trading.rules.RuleFactory;
import edu.stocksim.trading.screening.ScreenerFactory;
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
 * through MockMvc.
 */
public class TradingSystem implements AutoCloseable {

    public static final double BUY_FRACTION = 0.2;
    public static final int RESCREEN_EVERY = 5;

    public final InMemoryBroker broker = new InMemoryBroker();
    final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    // Market Data Service
    public final FixtureStockApiClient api = new FixtureStockApiClient();
    public final Map<TradingMode, MarketDataSource> sources = Map.of(
            TradingMode.HISTORICAL, new HistoricalDataAdapter(api),
            TradingMode.LIVE, new LiveDataAdapter(api));
    final CapabilitiesController capabilities = new CapabilitiesController(sources);
    final MarketDataPublisher marketData = new MarketDataPublisher(sources, broker, Runnable::run, scheduler,
            Clock.systemUTC());

    // Trading Service
    public final BarFeed feed = new BarFeed();
    public final TradingEngineRegistry registry = new TradingEngineRegistry(feed,
            () -> new TradingEngine(feed, broker, new ScreenerFactory(), new StrategyFactory(new RuleFactory()),
                    BUY_FRACTION, RESCREEN_EVERY),
            scheduler, Duration.ofMinutes(1));

    // API & Portfolio Service
    public final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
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
    final SessionService sessions = new SessionService(portfolios, marketDataClient, broker,
            TransactionOperations.withoutTransaction());
    public final MockMvc rest = MockMvcBuilders
            .standaloneSetup(new SessionController(sessions, portfolios, candidates, performance, trades))
            .setControllerAdvice(new ApiErrors())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Json.mapper()))
            .build();

    public TradingSystem() {
        executor.addObserver(new TradeResultPublisher(broker));
        executor.addObserver(new TradeLogger());

        broker.consume(RabbitTopology.Q_MD_SESSION, m -> marketData.onSessionStarted(Json.read(m.getBody(), SessionConfig.class)));
        broker.consume(RabbitTopology.Q_TRADING_SESSION, m -> registry.onSessionStarted(Json.read(m.getBody(), SessionConfig.class)));
        broker.consumeBars(feed);
        broker.consume(RabbitTopology.Q_TRADING_RESULTS, m -> registry.onTradeResult(Json.read(m.getBody(), Trade.class)));
        broker.consume(RabbitTopology.Q_PORTFOLIO_ORDERS, executor::onMessage);
        broker.consume(RabbitTopology.Q_PORTFOLIO_CANDIDATES, m -> candidates.onMessage(Json.read(m.getBody(), CandidatesMessage.class)));
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
