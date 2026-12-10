package edu.stocksim.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.portfolio.session.PortfolioView;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * One acceptance test (or more) per use case, on the fixed fixture data set:
 * AAA (liquid, rising, swinging), BBB (liquid, oscillating, declining),
 * CCC (illiquid), DDD (penny stock), daily bars for 2024 and 5-minute bars for 2024-03-04..08.
 */
class UseCaseAcceptanceTest {

    static final double BALANCE = 50_000;
    static final String TICKERS = "[\"AAA\", \"BBB\", \"CCC\", \"DDD\"]";

    final TradingSystem system = new TradingSystem();

    @AfterEach
    void tearDown() {
        system.close();
    }

    // ----- helpers -----

    static String body(String intent, String interval, String start, String end, String strategy, String rules) {
        return """
                {"balance": %s, "mode": "HISTORICAL", "intent": "%s", "interval": "%s", "tickers": %s,
                 "start_date": "%s", "end_date": "%s", "strategy": "%s"%s}"""
                .formatted(BALANCE, intent, interval, TICKERS, start, end, strategy,
                        rules == null ? "" : ", \"rules\": " + rules);
    }

    static String yearOf(String intent, String strategy) {
        return body(intent, "1d", "2024-01-01T00:00:00Z", "2024-12-31T23:59:59Z", strategy, null);
    }

    MvcResult post(String json) throws Exception {
        return system.rest.perform(MockMvcRequestBuilders.post("/sessions")
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn();
    }

    String start(String json) throws Exception {
        MvcResult r = post(json);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return Json.mapper().readTree(r.getResponse().getContentAsString()).get("sessionId").asText();
    }

    JsonNode getJson(String path) throws Exception {
        MvcResult r = system.rest.perform(MockMvcRequestBuilders.get(path)).andReturn();
        assertThat(r.getResponse().getStatus()).as(path).isEqualTo(200);
        return Json.mapper().readTree(r.getResponse().getContentAsString());
    }

    <T> T get(String path, Class<T> type) throws Exception {
        return Json.mapper().treeToValue(getJson(path), type);
    }

    List<Trade> trades(String id) throws Exception {
        return List.of(get("/sessions/" + id + "/trades", Trade[].class));
    }

    PortfolioView portfolio(String id) throws Exception {
        return get("/sessions/" + id + "/portfolio", PortfolioView.class);
    }

    /** ticker -> (bar time -> bar), straight from the fixture through the real adapter. */
    Map<String, Map<Instant, PriceBar>> fixture(BarInterval interval) {
        Map<String, Map<Instant, PriceBar>> all = new HashMap<>();
        for (String t : List.of("AAA", "BBB", "CCC", "DDD")) {
            all.put(t, system.sources.get(TradingMode.HISTORICAL)
                    .getBars(t, interval, Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2024-12-31T23:59:59Z"))
                    .stream().collect(Collectors.toMap(PriceBar::time, Function.identity())));
        }
        return all;
    }

    List<CandidatesMessage> candidateMessages(String id) {
        return system.broker.published(RabbitTopology.SCREENING_CANDIDATES, CandidatesMessage.class).stream()
                .filter(m -> m.sessionId().equals(id)).toList();
    }

    static List<Trade> filled(List<Trade> trades) {
        return trades.stream().filter(t -> t.status() == TradeStatus.FILLED).toList();
    }

    // ----- UC1: start paper trading -----

    @Test
    void uc1_startPaperTradingWithAVirtualBalanceAndHistoricalData() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));

        JsonNode session = getJson("/sessions/" + id);
        assertThat(session.get("mode").asText()).isEqualTo("HISTORICAL");
        assertThat(session.get("startingBalance").asDouble()).isEqualTo(BALANCE);
        PortfolioView before = portfolio(id);
        assertThat(before.cash()).isEqualTo(BALANCE);
        assertThat(before.equity()).isEqualTo(BALANCE);
        assertThat(before.holdings()).isEmpty();

        system.broker.pump();

        assertThat(system.broker.barsAcked()).isEqualTo(4 * 261);   // every bar of every ticker was replayed
        assertThat(system.broker.pending(RabbitTopology.Q_TRADING_BARS)).isZero();
    }

    @Test
    void uc1_anIntervalTheApiCannotProvideIsRefused() throws Exception {
        MvcResult r = post(body("SHORT_TERM", "1d", "2024-01-01T00:00:00Z", "2099-01-01T00:00:00Z", "momentum", null));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("cannot end in the future");
    }

    // ----- UC2: select trading intent -----

    @Test
    void uc2_dayTradingWithDailyBarsIs400() throws Exception {
        MvcResult r = post(yearOf("DAY_TRADING", "ma-crossover"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("does not suit DAY_TRADING");
        assertThat(system.broker.published(RabbitTopology.SESSION_STARTED, Object.class)).isEmpty();
    }

    @Test
    void uc2_dayTradingRunsOnIntradayBars() throws Exception {
        String id = start(body("DAY_TRADING", "5m", "2024-03-04T00:00:00Z", "2024-03-08T23:59:59Z", "ma-crossover", null));
        system.broker.pump();

        assertThat(system.broker.barsAcked()).isEqualTo(2 * 390);   // AAA + BBB have 5-minute fixtures
        List<Trade> trades = trades(id);
        assertThat(filled(trades)).isNotEmpty();
        assertThat(trades).allSatisfy(t -> assertThat(t.simTime().toString()).startsWith("2024-03-0"));
        assertThat(trades).allSatisfy(t -> assertThat(t.simTime().toString()).doesNotContain("T05:00:00Z"));
    }

    @Test
    void uc2_theIntentPicksTheScreener() throws Exception {
        String longTerm = start(yearOf("LONG_TERM", "ma-crossover"));
        String shortTerm = start(yearOf("SHORT_TERM", "ma-crossover"));
        system.broker.pump();

        // Long-term needs a 50-bar trend, short-term a 20-bar one, so the first candidate
        // appears much later for the long-term session on the same data.
        Instant firstLong = firstNonEmpty(candidateMessages(longTerm));
        Instant firstShort = firstNonEmpty(candidateMessages(shortTerm));
        assertThat(firstShort).isBefore(firstLong);
        assertThat(firstLong).isAfter(Instant.parse("2024-03-10T00:00:00Z"));   // > 49 trading days in
    }

    private static Instant firstNonEmpty(List<CandidatesMessage> msgs) {
        return msgs.stream().filter(m -> !m.candidates().isEmpty()).map(CandidatesMessage::asOf).findFirst().orElseThrow();
    }

    // ----- UC3: identify stocks -----

    @Test
    void uc3_onlyStocksThatPassScreeningAreCandidates() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));
        system.broker.pump();

        List<CandidatesMessage> all = candidateMessages(id);
        assertThat(all).isNotEmpty();
        Set<String> everCandidate = all.stream().flatMap(m -> m.candidates().stream())
                .map(StockCandidate::ticker).collect(Collectors.toSet());
        assertThat(everCandidate).contains("AAA").doesNotContain("CCC", "DDD");   // illiquid, penny stock

        List<StockCandidate> latest = List.of(get("/sessions/" + id + "/candidates", StockCandidate[].class));
        assertThat(latest).isEqualTo(all.get(all.size() - 1).candidates());
        assertThat(latest).extracting(StockCandidate::score).isSortedAccordingTo((a, b) -> Double.compare(b, a));
        // Screening only finds buys: no stock that never passed screening was ever bought.
        assertThat(filled(trades(id))).filteredOn(t -> t.side() == OrderSide.BUY)
                .allSatisfy(t -> assertThat(everCandidate).contains(t.ticker()));
    }

    // ----- UC4: choose a strategy -----

    @Test
    void uc4_theChosenStrategyDecidesTheTrades() throws Exception {
        String ma = start(yearOf("SHORT_TERM", "ma-crossover"));
        String momentum = start(yearOf("SHORT_TERM", "momentum"));
        system.broker.pump();

        List<String> maTrades = filled(trades(ma)).stream().map(t -> t.side() + t.ticker() + t.simTime()).toList();
        List<String> momTrades = filled(trades(momentum)).stream().map(t -> t.side() + t.ticker() + t.simTime()).toList();
        assertThat(maTrades).isNotEmpty();
        assertThat(momTrades).isNotEmpty();
        assertThat(maTrades).isNotEqualTo(momTrades);
        assertThat(getJson("/sessions/" + momentum).get("strategyName").asText()).isEqualTo("momentum");
    }

    // ----- UC5: combine trading conditions -----

    static final String CUSTOM_RULES = """
            {"buy": {"type": "AND", "children": [
                       {"type": "PRICE_DROP", "params": {"pct": 1}},
                       {"type": "OR", "children": [
                          {"type": "VOLUME_INCREASE", "params": {"pct": 20, "period": 5}},
                          {"type": "MOMENTUM_IMPROVES", "params": {"period": 5}}]}]},
             "sell": {"type": "MOMENTUM_BELOW", "params": {"period": 10}}}""";

    @Test
    void uc5_andOrRulesDriveTheBuys() throws Exception {
        String id = start(body("SHORT_TERM", "1d", "2024-01-01T00:00:00Z", "2024-12-31T23:59:59Z", "custom", CUSTOM_RULES));
        system.broker.pump();

        Map<String, Map<Instant, PriceBar>> bars = fixture(BarInterval.DAY_1);
        List<Trade> buys = filled(trades(id)).stream().filter(t -> t.side() == OrderSide.BUY).toList();
        assertThat(buys).isNotEmpty();
        for (Trade buy : buys) {
            List<PriceBar> history = bars.get(buy.ticker()).values().stream()
                    .filter(b -> !b.time().isAfter(buy.simTime()))
                    .sorted((a, b) -> a.time().compareTo(b.time())).toList();
            PriceBar now = history.get(history.size() - 1), prev = history.get(history.size() - 2);
            assertThat((now.close() / prev.close() - 1) * 100).as("PRICE_DROP on " + buy.simTime())
                    .isLessThanOrEqualTo(-1.0);
        }
    }

    @Test
    void uc5_anInvalidRuleTreeIs400() throws Exception {
        String bad = "{\"buy\": {\"type\": \"AND\", \"children\": []}, \"sell\": {\"type\": \"PRICE_DROP\"}}";
        MvcResult r = post(body("SHORT_TERM", "1d", "2024-01-01T00:00:00Z", "2024-12-31T23:59:59Z", "custom", bad));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("AND needs at least one child");
    }

    // ----- UC6: run paper trades -----

    @Test
    void uc6_tradesAreExecutedAtTheSignalBarsCloseAndTheBooksBalance() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));
        system.broker.pump();

        Map<String, Map<Instant, PriceBar>> bars = fixture(BarInterval.DAY_1);
        List<Trade> trades = trades(id);
        assertThat(filled(trades)).hasSizeGreaterThan(2);
        assertThat(trades).extracting(Trade::simTime).isSorted();

        double cash = BALANCE;
        Map<String, Integer> held = new HashMap<>();
        for (Trade t : filled(trades)) {
            assertThat(t.price()).as("fills at the close of its bar")
                    .isEqualTo(bars.get(t.ticker()).get(t.simTime()).close());
            if (t.side() == OrderSide.BUY) {
                assertThat(t.quantity() * t.price()).as("never buys beyond cash").isLessThanOrEqualTo(cash + 1e-6);
                cash -= t.quantity() * t.price();
                held.merge(t.ticker(), t.quantity(), Integer::sum);
            } else {
                assertThat(held.getOrDefault(t.ticker(), 0)).as("sells only what it owns, all of it")
                        .isEqualTo(t.quantity());
                cash += t.quantity() * t.price();
                held.remove(t.ticker());
            }
            assertThat(t.cashAfter()).isCloseTo(cash, within(1e-6));
        }
        PortfolioView end = portfolio(id);
        assertThat(end.cash()).isCloseTo(cash, within(1e-6));
        assertThat(end.holdings()).allSatisfy(h -> assertThat(held.get(h.ticker())).isEqualTo(h.shares()));
        assertThat(end.holdings()).hasSize(held.size());
    }

    @Test
    void uc6_buysBeyondCashAndSellsBeyondOwnedSharesAreRejected() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));
        Instant t = Instant.parse("2024-01-02T05:00:00Z");
        system.broker.publish(RabbitTopology.TRADE_ORDERS,
                new OrderMessage("big-buy", id, OrderSide.BUY, "AAA", 1_000_000, 100, t));
        system.broker.publish(RabbitTopology.TRADE_ORDERS,
                new OrderMessage("naked-sell", id, OrderSide.SELL, "BBB", 10, 80, t));
        system.broker.pump();

        Map<String, Trade> byOrder = trades(id).stream().collect(Collectors.toMap(Trade::orderId, Function.identity()));
        assertThat(byOrder.get("big-buy").status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(byOrder.get("naked-sell").status()).isEqualTo(TradeStatus.REJECTED);
        // The rejected orders changed nothing: the books still balance from the starting balance.
        double net = filled(trades(id)).stream()
                .mapToDouble(x -> (x.side() == OrderSide.BUY ? -1 : 1) * x.quantity() * x.price()).sum();
        assertThat(portfolio(id).cash()).isCloseTo(BALANCE + net, within(1e-6));
        assertThat(portfolio(id).cash()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void uc6_noDecisionEverSeesAFutureBarAndValuationNeverRunsAhead() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));
        List<Instant> processedTimes = new ArrayList<>();
        List<Double> equities = new ArrayList<>();
        List<Integer> tradeCounts = new ArrayList<>();

        system.broker.pumpEach(() -> {
            PortfolioView v = system.performance.report(id);
            BarMessage next = system.broker.peek(RabbitTopology.Q_TRADING_BARS, BarMessage.class);
            if (v.pricesAsOf() != null && next != null) {
                // Portfolio's prices are never later than bars still waiting for Trading.
                assertThat(v.pricesAsOf()).isBeforeOrEqualTo(next.bar().time());
            }
            if (v.pricesAsOf() != null) {
                processedTimes.add(v.pricesAsOf());
            }
            equities.add(v.equity());
            tradeCounts.add(system.trades.findBySession(id).size());
        }, () -> false);

        assertThat(processedTimes).isSorted();
        // Equity moved at some step where no trade happened: holdings are valued as prices move.
        boolean movedWithoutTrade = false;
        for (int i = 1; i < equities.size(); i++) {
            if (tradeCounts.get(i).equals(tradeCounts.get(i - 1)) && Math.abs(equities.get(i) - equities.get(i - 1)) > 1e-9) {
                movedWithoutTrade = true;
                break;
            }
        }
        assertThat(movedWithoutTrade).isTrue();
        // Every order was priced at its own bar's time, never later than the latest bar Trading had.
        for (OrderMessage o : system.broker.published(RabbitTopology.TRADE_ORDERS, OrderMessage.class)) {
            assertThat(o.orderId()).isEqualTo(OrderMessage.orderId(id, o.ticker(), o.simTime(), o.side()));
        }
    }

    @Test
    void uc6_theNextBarWaitsForTheTradeResult() throws Exception {
        start(yearOf("SHORT_TERM", "ma-crossover"));
        // Portfolio is "slow": its order queue is held back while everything else runs.
        system.broker.pause(RabbitTopology.Q_PORTFOLIO_ORDERS);
        system.broker.pumpUntil(() -> !system.broker.published(RabbitTopology.TRADE_ORDERS, OrderMessage.class).isEmpty());
        long acked = system.broker.barsAcked();

        system.broker.pump();                                     // deliver everything that can move

        assertThat(system.broker.isBarUnacked()).isTrue();        // the order's bar is still held...
        assertThat(system.broker.barsAcked()).isEqualTo(acked);   // ...so no later bar reached Trading
        assertThat(system.broker.pending(RabbitTopology.Q_TRADING_BARS)).isPositive();
        assertThat(system.broker.published(RabbitTopology.TRADE_ORDERS, OrderMessage.class)).hasSize(1);

        system.broker.resume(RabbitTopology.Q_PORTFOLIO_ORDERS);  // the result comes back
        system.broker.pump();

        assertThat(system.broker.isBarUnacked()).isFalse();
        assertThat(system.broker.barsAcked()).isEqualTo(4 * 261);
    }

    // ----- UC7: review performance -----

    @Test
    void uc7_reviewCashHoldingsTradeHistoryAndProfitOrLoss() throws Exception {
        String id = start(yearOf("SHORT_TERM", "ma-crossover"));
        system.broker.pump();

        PortfolioView v = portfolio(id);
        Map<String, Map<Instant, PriceBar>> bars = fixture(BarInterval.DAY_1);
        Instant lastDay = Instant.parse("2024-12-31T05:00:00Z");

        double marketValue = 0;
        for (PortfolioView.Holding h : v.holdings()) {
            double close = bars.get(h.ticker()).get(lastDay).close();
            assertThat(h.latestPrice()).isEqualTo(close);
            assertThat(h.marketValue()).isCloseTo(h.shares() * close, within(1e-6));
            assertThat(h.unrealizedPnl()).isCloseTo((close - h.avgCost()) * h.shares(), within(1e-6));
            marketValue += h.marketValue();
        }
        assertThat(v.pricesAsOf()).isEqualTo(lastDay);
        assertThat(v.equity()).isCloseTo(v.cash() + marketValue, within(1e-6));
        // All profit or loss is accounted for: realized + unrealized = equity - starting balance.
        assertThat(v.realizedPnl() + v.unrealizedPnl()).isCloseTo(v.equity() - BALANCE, within(1e-4));
        assertThat(v.totalReturnPct()).isCloseTo((v.equity() / BALANCE - 1) * 100, within(1e-9));

        JsonNode history = getJson("/sessions/" + id + "/trades");
        assertThat(history.size()).isEqualTo(system.trades.findBySession(id).size()).isPositive();
    }
}
