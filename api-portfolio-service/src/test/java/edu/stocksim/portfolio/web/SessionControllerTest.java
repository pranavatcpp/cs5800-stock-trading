package edu.stocksim.portfolio.web;

import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.portfolio.marketdata.MarketDataUnavailableException;
import edu.stocksim.portfolio.order.OrderExecutor;
import edu.stocksim.portfolio.order.TradeOrder;
import edu.stocksim.portfolio.session.CandidateStore;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.session.SessionFailures;
import edu.stocksim.portfolio.session.SessionService;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.portfolio.testing.InMemoryTradeRepository;
import edu.stocksim.portfolio.testing.RecordingPublisher;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messaging.Json;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Our REST API, through MockMvc with the real JSON setup and error mapping. */
class SessionControllerTest {

    final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
    final InMemoryTradeRepository trades = new InMemoryTradeRepository();
    final PerformanceTracker tracker = new PerformanceTracker(portfolios);
    final CandidateStore candidates = new CandidateStore();
    volatile boolean marketDataDown;

    final MarketDataClient marketData = new MarketDataClient(null) {
        @Override
        public SupportCheck check(BarInterval i, Instant f, Instant t, TradingMode m) {
            if (marketDataDown) {
                throw new MarketDataUnavailableException("market data service unavailable", null);
            }
            return SupportCheck.ok();
        }
    };

    final RecordingPublisher publisher = new RecordingPublisher();
    final SessionFailures failures = new SessionFailures(portfolios, TransactionOperations.withoutTransaction());
    final SessionService sessions = new SessionService(portfolios, marketData, publisher,
            TransactionOperations.withoutTransaction(), new SessionFailureReporter(publisher, "api-portfolio-service",
            java.time.Clock.systemUTC(), failures::record));

    final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new SessionController(sessions, portfolios, candidates, tracker, trades))
            .setControllerAdvice(new ApiErrors())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Json.mapper()))
            .build();

    static final String BODY = """
            {"balance": 50000, "mode": "HISTORICAL", "intent": "%s", "interval": "%s",
             "tickers": ["AAPL", "MSFT"], "start_date": "2024-01-01T00:00:00Z",
             "end_date": "2024-06-01T00:00:00Z", "strategy": "ma-crossover"}""";

    String create() throws Exception {
        MvcResult r = mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.formatted("SHORT_TERM", "1d")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/sessions/")))
                .andReturn();
        return Json.mapper().readTree(r.getResponse().getContentAsString()).get("sessionId").asText();
    }

    @Test
    void createsASessionAndReturnsItsId() throws Exception {
        String id = create();
        mvc.perform(get("/sessions/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interval").value("1d"))
                .andExpect(jsonPath("$.startingBalance").value(50000))
                .andExpect(jsonPath("$.tickers[1]").value("MSFT"));
    }

    @Test
    void dayTradingWithADailyIntervalIs400() throws Exception {
        mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.formatted("DAY_TRADING", "1d")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("does not suit DAY_TRADING")));
    }

    @Test
    void malformedJsonIs400() throws Exception {
        mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON).content("{\"interval\":\"7y\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("malformed request")));
    }

    @Test
    void marketDataDownIs503() throws Exception {
        marketDataDown = true;
        mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.formatted("SHORT_TERM", "1d")))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void unknownSessionsAre404() throws Exception {
        for (String path : List.of("", "/portfolio", "/trades", "/candidates", "/selections", "/status")) {
            mvc.perform(get("/sessions/nope" + path)).andExpect(status().isNotFound());
        }
    }

    @Test
    void statusShowsRunningThenTheFailureWithWhoFailedAndWhy() throws Exception {
        String id = create();
        mvc.perform(get("/sessions/" + id + "/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"));

        failures.onSessionFailed(new SessionFailedMessage(id, "trading-service",
                "could not process the AAPL bar at 2024-01-10T00:00:00Z: boom", Instant.parse("2024-12-10T10:00:00Z")));

        mvc.perform(get("/sessions/" + id + "/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failedBy").value("trading-service"))
                .andExpect(jsonPath("$.error").value(containsString("could not process the AAPL bar")))
                .andExpect(jsonPath("$.failedAt").value("2024-12-10T10:00:00Z"));
    }

    @Test
    void aSessionThatCannotBeStartedIs503WithTheReason() throws Exception {
        publisher.failOn.add(RabbitTopology.SESSION_STARTED);
        mvc.perform(post("/sessions").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.formatted("SHORT_TERM", "1d")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(containsString("session.started was not sent")));
    }

    @Test
    void portfolioTradesAndCandidatesAreServed() throws Exception {
        String id = create();
        OrderExecutor executor = new OrderExecutor(portfolios, trades, tracker, TransactionOperations.withoutTransaction());
        Instant t = Instant.parse("2024-01-10T00:00:00Z");
        executor.execute(TradeOrder.from(new OrderMessage("o1", id, OrderSide.BUY, "AAPL", 100, 150, t)));
        executor.execute(TradeOrder.from(new OrderMessage("o2", id, OrderSide.SELL, "MSFT", 1, 300, t)));
        tracker.onPriceProcessed(id, "AAPL", t, 160);
        candidates.onCandidates(id, List.of(new StockCandidate("AAPL", 0.12)));

        mvc.perform(get("/sessions/" + id + "/portfolio"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cash").value(35_000))
                .andExpect(jsonPath("$.holdings[0].ticker").value("AAPL"))
                .andExpect(jsonPath("$.holdings[0].latestPrice").value(160))
                .andExpect(jsonPath("$.holdings[0].unrealizedPnl").value(1_000))
                .andExpect(jsonPath("$.equity").value(51_000))
                .andExpect(jsonPath("$.pricesAsOf").value("2024-01-10T00:00:00Z"));
        mvc.perform(get("/sessions/" + id + "/trades"))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("FILLED"))
                .andExpect(jsonPath("$[1].status").value("REJECTED"));
        mvc.perform(get("/sessions/" + id + "/candidates"))
                .andExpect(jsonPath("$[0].ticker").value("AAPL"));
    }

    @Test
    void selectionsKeepEveryPickedStockAfterTheLatestScreeningDropsIt() throws Exception {
        String id = create();
        Instant jan = Instant.parse("2024-01-10T00:00:00Z"), feb = Instant.parse("2024-02-10T00:00:00Z");
        candidates.onCandidates(id, jan, List.of(new StockCandidate("AAPL", 0.12), new StockCandidate("MSFT", 0.05)));
        candidates.onCandidates(id, feb, List.of(new StockCandidate("MSFT", 0.08)));

        mvc.perform(get("/sessions/" + id + "/candidates"))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/sessions/" + id + "/selections"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].ticker").value("MSFT"))
                .andExpect(jsonPath("$[0].current").value(true))
                .andExpect(jsonPath("$[0].rank").value(1))
                .andExpect(jsonPath("$[0].score").value(0.08))
                .andExpect(jsonPath("$[0].asOf").value("2024-02-10T00:00:00Z"))
                .andExpect(jsonPath("$[1].ticker").value("AAPL"))
                .andExpect(jsonPath("$[1].current").value(false))
                .andExpect(jsonPath("$[1].score").value(0.12))
                .andExpect(jsonPath("$[1].asOf").value("2024-01-10T00:00:00Z"));

        candidates.onCandidates(id, Instant.parse("2024-03-10T00:00:00Z"), List.of());
        mvc.perform(get("/sessions/" + id + "/selections"))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].ticker").value("MSFT"))
                .andExpect(jsonPath("$[0].current").value(false));
    }
}
