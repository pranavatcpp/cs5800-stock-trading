package edu.stocksim.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.trading.engine.StrategyFactory;
import edu.stocksim.trading.engine.TradingStrategy;
import edu.stocksim.trading.rules.RuleFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An error anywhere stops that simulation and shows why, instead of skipping the failing
 * piece or leaving the session stuck. Runs all three services on the fixture data.
 */
class FailureAcceptanceTest {

    static final String YEAR = """
            {"balance": 50000, "mode": "HISTORICAL", "intent": "SHORT_TERM", "interval": "1d", "tickers": %s,
             "start_date": "2024-01-01T00:00:00Z", "end_date": "2024-12-31T23:59:59Z", "strategy": "%s"}""";
    static final String FIXTURE_TICKERS = "[\"AAA\", \"BBB\", \"CCC\", \"DDD\"]";

    /** "ma-crossover" sessions get a strategy that throws on its 20th decision; others are real. */
    static final class ThrowingStrategies extends StrategyFactory {
        final AtomicInteger decisions = new AtomicInteger();

        ThrowingStrategies() {
            super(new RuleFactory());
        }

        @Override
        public TradingStrategy create(String name, TradingIntent intent, Rules rules) {
            TradingStrategy real = super.create(name, intent, rules);
            if (!"ma-crossover".equals(name)) {
                return real;
            }
            return ctx -> {
                if (decisions.incrementAndGet() == 20) {
                    throw new ArithmeticException("division by zero in the indicator");
                }
                return real.decide(ctx);
            };
        }
    }

    TradingSystem system = new TradingSystem();

    @AfterEach
    void tearDown() {
        system.close();
    }

    String start(String json) throws Exception {
        MvcResult r = system.rest.perform(MockMvcRequestBuilders.post("/sessions")
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return Json.mapper().readTree(r.getResponse().getContentAsString()).get("sessionId").asText();
    }

    JsonNode status(String id) throws Exception {
        MvcResult r = system.rest.perform(MockMvcRequestBuilders.get("/sessions/" + id + "/status")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return Json.mapper().readTree(r.getResponse().getContentAsString());
    }

    List<PriceProcessedMessage> prices(String id) {
        return system.broker.published(RabbitTopology.PRICE_PROCESSED, PriceProcessedMessage.class).stream()
                .filter(p -> p.sessionId().equals(id)).toList();
    }

    @Test
    void aBarThatFailsToProcessStopsThatSimulationShowsWhyAndBlocksNoOther() throws Exception {
        system.close();
        system = new TradingSystem(new ThrowingStrategies());
        String failing = start(YEAR.formatted(FIXTURE_TICKERS, "ma-crossover"));
        String healthy = start(YEAR.formatted(FIXTURE_TICKERS, "momentum"));

        system.broker.pump();

        JsonNode s = status(failing);
        assertThat(s.get("status").asText()).isEqualTo("FAILED");
        assertThat(s.get("failedBy").asText()).isEqualTo("trading-service");
        assertThat(s.get("error").asText()).contains("could not process the", "division by zero in the indicator");

        assertThat(system.broker.isBarUnacked()).as("no bar left stuck").isFalse();
        assertThat(system.broker.pending(RabbitTopology.Q_TRADING_BARS)).isZero();

        // The healthy session ran to the last bar of the year; the failed one stopped early.
        assertThat(status(healthy).get("status").asText()).isEqualTo("RUNNING");
        Instant lastBar = system.sources.get(edu.stocksim.shared.domain.TradingMode.HISTORICAL)
                .getBars("AAA", edu.stocksim.shared.domain.BarInterval.DAY_1,
                        Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2024-12-31T23:59:59Z"))
                .stream().map(b -> b.time()).max(Instant::compareTo).orElseThrow();
        assertThat(prices(healthy).get(prices(healthy).size() - 1).time()).isEqualTo(lastBar);
        assertThat(prices(failing).size()).isLessThan(prices(healthy).size());
    }

    @Test
    void anOrderThatCannotBeExecutedFailsTheSessionAndReleasesTheWaitingBar() throws Exception {
        system.ordersFail = true;                             // the database is down
        String id = start(YEAR.formatted(FIXTURE_TICKERS, "momentum"));

        system.broker.pump();                                 // returns: nothing waits forever

        JsonNode s = status(id);
        assertThat(s.get("status").asText()).isEqualTo("FAILED");
        assertThat(s.get("failedBy").asText()).isEqualTo("api-portfolio-service");
        assertThat(s.get("error").asText()).contains("trade.orders", "connection to the database was lost");
        assertThat(system.broker.isBarUnacked()).isFalse();
        assertThat(system.registry.failureOf(id)).contains("api-portfolio-service");
        assertThat(system.trades.findBySession(id)).isEmpty();
    }

    @Test
    void aSessionWithNoMarketDataFailsInsteadOfWaitingForBarsThatNeverCome() throws Exception {
        String id = start(YEAR.formatted("[\"ZZZ\"]", "momentum"));

        system.broker.pump();

        JsonNode s = status(id);
        assertThat(s.get("status").asText()).isEqualTo("FAILED");
        assertThat(s.get("failedBy").asText()).isEqualTo("market-data-service");
        assertThat(s.get("error").asText()).contains("no 1d market data for [ZZZ]");
        assertThat(system.registry.failureOf(id)).isNotNull();   // Trading knows too
    }

    @Test
    void aSessionThatRunsCleanlyStaysRunning() throws Exception {
        String id = start(YEAR.formatted(FIXTURE_TICKERS, "momentum"));
        system.broker.pump();
        assertThat(status(id).get("status").asText()).isEqualTo("RUNNING");
        assertThat(system.broker.published(RabbitTopology.SESSION_FAILED, Object.class)).isEmpty();
    }
}
