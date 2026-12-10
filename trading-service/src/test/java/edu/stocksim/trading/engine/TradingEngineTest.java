package edu.stocksim.trading.engine;

import com.rabbitmq.client.Channel;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Signal;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.BarFeed;
import edu.stocksim.trading.Bars;
import edu.stocksim.trading.rules.RuleFactory;
import edu.stocksim.trading.screening.ScreenCheck;
import edu.stocksim.trading.screening.ScreenerFactory;
import edu.stocksim.trading.screening.StockScreener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The engine through its real collaborators: BarFeed (ack rules), the registry (routing by
 * session) and a recording publisher. Screener and strategy are stubs we steer per test.
 */
class TradingEngineTest {

    static final String S = "s1";
    static final double BALANCE = 10_000;

    // ----- harness -----

    /** Records acked delivery tags. */
    final List<Long> acks = new CopyOnWriteArrayList<>();
    final Channel channel = (Channel) Proxy.newProxyInstance(Channel.class.getClassLoader(),
            new Class<?>[]{Channel.class}, (p, m, a) -> {
                if (m.getName().equals("basicAck")) {
                    acks.add((Long) a[0]);
                }
                return null;
            });

    record Published(String key, Object message) {
    }

    /** Records every publish; an optional hook runs on each one (e.g. to answer orders). */
    final List<Published> published = new CopyOnWriteArrayList<>();
    volatile Consumer<Published> onPublish = p -> { };
    final MessagePublisher publisher = (key, message) -> {
        Published p = new Published(key, message);
        published.add(p);
        onPublish.accept(p);
    };

    /** Tickers the stub screener lets through. */
    final Set<String> screenable = new CopyOnWriteArraySet<>();
    /** Every (ticker -> latest bar time) the screener saw, to check for look-ahead. */
    final List<Instant> screenerLatest = new CopyOnWriteArrayList<>();

    final ScreenerFactory screeners = new ScreenerFactory() {
        @Override
        public StockScreener forIntent(TradingIntent intent) {
            return new StockScreener() {
                @Override
                protected ScreenCheck buildChain() {
                    return new ScreenCheck() {
                        @Override
                        protected boolean passes(List<PriceBar> bars) {
                            screenerLatest.add(bars.get(bars.size() - 1).time());
                            return screenable.contains(bars.get(0).ticker());
                        }
                    };
                }

                @Override
                protected double score(List<PriceBar> bars) {
                    return 1;
                }
            };
        }
    };

    /** Every context the strategy was asked to decide on. */
    final List<MarketContext> decided = new CopyOnWriteArrayList<>();
    volatile Function<MarketContext, Signal> decision = ctx -> Signal.HOLD;

    final StrategyFactory strategies = new StrategyFactory(new RuleFactory()) {
        @Override
        public TradingStrategy create(String name, TradingIntent intent, Rules rules) {
            if ("bad".equals(name)) {
                throw new IllegalArgumentException("unknown strategy: bad");
            }
            return ctx -> {
                decided.add(ctx);
                return decision.apply(ctx);
            };
        }
    };

    final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    BarFeed feed;
    TradingEngineRegistry registry = registry(Duration.ofSeconds(30));
    long nextTag = 1;

    /** A fresh feed and registry, so exactly one registry observes the bars. */
    TradingEngineRegistry registry(Duration orphanTimeout) {
        BarFeed f = new BarFeed();
        feed = f;
        return new TradingEngineRegistry(f,
                () -> new TradingEngine(f, publisher, screeners, strategies, 0.2, 1),
                scheduler, orphanTimeout);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdownNow();
    }

    static SessionConfig session(String id, String strategy) {
        return new SessionConfig(id, TradingMode.HISTORICAL, TradingIntent.SHORT_TERM, BarInterval.DAY_1,
                List.of("A", "B"), Bars.T0, Bars.T0.plus(Duration.ofDays(30)), BALANCE, strategy, null);
    }

    void start() {
        registry.onSessionStarted(session(S, "stub"));
    }

    /** Delivers a bar through BarFeed exactly as the bars container would. Returns its tag. */
    long deliver(String sessionId, PriceBar bar) throws Exception {
        long tag = nextTag++;
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(tag);
        feed.onMessage(new Message(Json.mapper().writeValueAsBytes(new BarMessage(sessionId, bar)), props), channel);
        return tag;
    }

    long deliver(PriceBar bar) throws Exception {
        return deliver(S, bar);
    }

    List<OrderMessage> orders() {
        return published.stream().filter(p -> p.key().equals(RabbitTopology.TRADE_ORDERS))
                .map(p -> (OrderMessage) p.message()).toList();
    }

    List<String> keys() {
        return published.stream().map(Published::key).toList();
    }

    static Trade result(OrderMessage o, TradeStatus status, double cashAfter) {
        return new Trade("t-" + o.orderId(), o.orderId(), o.sessionId(), o.side(), o.ticker(),
                o.quantity(), o.price(), o.simTime(), status, cashAfter);
    }

    static Trade filled(OrderMessage o, double cashBefore) {
        double value = o.quantity() * o.price();
        return result(o, TradeStatus.FILLED, o.side() == OrderSide.BUY ? cashBefore - value : cashBefore + value);
    }

    static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2_000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(condition.getAsBoolean()).as("condition within 2s").isTrue();
    }

    TradingEngine engine() {
        return registry.engine(S);
    }

    /** Buys A on day 0 and fills it; returns the filled quantity. */
    int buyA() throws Exception {
        screenable.add("A");
        decision = ctx -> ctx.isOwned() ? Signal.HOLD : Signal.BUY;
        deliver(Bars.bar("A", 0, 100, 1));
        OrderMessage buy = orders().get(orders().size() - 1);
        registry.onTradeResult(filled(buy, BALANCE));
        return buy.quantity();
    }

    // ----- tests -----

    @Test
    void onlyTheStockWhoseBarArrivedIsEvaluated() throws Exception {
        start();
        screenable.addAll(List.of("A", "B"));

        deliver(Bars.bar("A", 0, 10, 1));
        deliver(Bars.bar("B", 0, 20, 1));
        deliver(Bars.bar("A", 1, 11, 1));

        assertThat(decided).extracting(MarketContext::ticker).containsExactly("A", "B", "A");
        assertThat(decided).allSatisfy(ctx ->
                assertThat(ctx.bars()).allSatisfy(b -> assertThat(b.ticker()).isEqualTo(ctx.ticker())));
    }

    @Test
    void aStockThatIsNeitherOwnedNorACandidateIsNotEvaluated() throws Exception {
        start();
        deliver(Bars.bar("A", 0, 10, 1));
        assertThat(decided).isEmpty();
        assertThat(acks).containsExactly(1L);
    }

    @Test
    void anOwnedStockGetsItsSellCheckEvenWhenNoLongerACandidate() throws Exception {
        start();
        int qty = buyA();
        assertThat(engine().positions()).containsEntry("A", qty);

        screenable.clear();                                   // A no longer passes screening
        decision = ctx -> ctx.isOwned() ? Signal.SELL : Signal.BUY;
        deliver(Bars.bar("A", 1, 105, 1));

        assertThat(engine().candidates()).isEmpty();
        MarketContext last = decided.get(decided.size() - 1);
        assertThat(last.isOwned()).isTrue();
        OrderMessage sell = orders().get(1);
        assertThat(sell.side()).isEqualTo(OrderSide.SELL);
        assertThat(sell.quantity()).isEqualTo(qty);           // whole position
    }

    @Test
    void theNextBarIsNotProcessedUntilEveryOrderHasAResult() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;

        long tag = deliver(Bars.bar("A", 0, 100, 1));

        assertThat(acks).isEmpty();                           // bar held -> RabbitMQ sends nothing more
        assertThat(feed.isHeld()).isTrue();
        assertThat(engine().awaitingResults()).hasSize(1);

        registry.onTradeResult(filled(orders().get(0), BALANCE));

        assertThat(acks).containsExactly(tag);
        assertThat(feed.isHeld()).isFalse();
    }

    @Test
    void priceProcessedIsPublishedOnlyAfterTheBarsResultsAreIn() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;

        deliver(Bars.bar("A", 0, 100, 1));
        assertThat(keys()).containsExactly(RabbitTopology.SCREENING_CANDIDATES, RabbitTopology.TRADE_ORDERS);

        registry.onTradeResult(filled(orders().get(0), BALANCE));

        assertThat(keys()).containsExactly(RabbitTopology.SCREENING_CANDIDATES, RabbitTopology.TRADE_ORDERS,
                RabbitTopology.PRICE_PROCESSED);
        PriceProcessedMessage p = (PriceProcessedMessage) published.get(2).message();
        assertThat(p).isEqualTo(new PriceProcessedMessage(S, "A", Bars.bar("A", 0, 100, 1).time(), 100));
    }

    @Test
    void aHoldBarIsFinishedAtOnceAndAckedExactlyOnce() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.HOLD;

        long tag = deliver(Bars.bar("A", 0, 100, 1));

        assertThat(acks).containsExactly(tag);
        assertThat(keys()).containsExactly(RabbitTopology.SCREENING_CANDIDATES, RabbitTopology.PRICE_PROCESSED);
        assertThat(orders()).isEmpty();
    }

    @Test
    void holdMovesOnToTheNextBarWithoutWaitingForAnyResult() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.HOLD;

        long first = deliver(Bars.bar("A", 0, 100, 1));
        long second = deliver(Bars.bar("A", 1, 101, 1));

        assertThat(acks).containsExactly(first, second);    // no trade.result was ever needed
        assertThat(feed.isHeld()).isFalse();
        assertThat(orders()).isEmpty();
        assertThat(engine().history("A")).hasSize(2);
    }

    @Test
    void aSellAlsoHoldsTheBarUntilItsResultArrives() throws Exception {
        start();
        int qty = buyA();
        decision = ctx -> ctx.isOwned() ? Signal.SELL : Signal.HOLD;

        long sellBar = deliver(Bars.bar("A", 1, 110, 1));

        assertThat(acks).doesNotContain(sellBar);
        assertThat(feed.isHeld()).isTrue();
        OrderMessage sell = orders().get(1);
        assertThat(sell.side()).isEqualTo(OrderSide.SELL);

        registry.onTradeResult(filled(sell, engine().cash()));

        assertThat(acks).contains(sellBar);
        assertThat(engine().positions()).doesNotContainKey("A");
        assertThat(engine().cash()).isEqualTo(BALANCE - qty * 100 + qty * 110);
    }

    @Test
    void aRejectedSellReleasesTheBarAndKeepsThePosition() throws Exception {
        start();
        int qty = buyA();
        decision = ctx -> ctx.isOwned() ? Signal.SELL : Signal.HOLD;
        long sellBar = deliver(Bars.bar("A", 1, 110, 1));

        registry.onTradeResult(result(orders().get(1), TradeStatus.REJECTED, engine().cash()));

        assertThat(acks).contains(sellBar);
        assertThat(engine().positions()).containsEntry("A", qty);
    }

    @Test
    void aDuplicateOrOlderBarDoesNotTriggerAnotherTrade() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;                         // would buy on any bar it evaluates
        deliver(Bars.bar("A", 5, 100, 1));
        registry.onTradeResult(result(orders().get(0), TradeStatus.REJECTED, BALANCE));   // still not owned

        long duplicate = deliver(Bars.bar("A", 5, 100, 1));
        long older = deliver(Bars.bar("A", 3, 90, 1));

        assertThat(orders()).hasSize(1);
        assertThat(acks).contains(duplicate, older);          // skipped, not stuck
        assertThat(decided).hasSize(1);
    }

    @Test
    void aResultThatArrivesBeforeOnBarReturnsStillReleasesTheBar() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> ctx.isOwned() ? Signal.HOLD : Signal.BUY;
        // The "Portfolio" answers on another thread while the bar thread is still inside onBar.
        onPublish = p -> {
            if (p.message() instanceof OrderMessage o) {
                new Thread(() -> registry.onTradeResult(filled(o, BALANCE))).start();
            }
        };

        long tag = deliver(Bars.bar("A", 0, 100, 1));

        await(() -> acks.size() == 1);
        assertThat(acks).containsExactly(tag);
        assertThat(engine().positions()).containsEntry("A", 20);
        assertThat(keys().get(keys().size() - 1)).isEqualTo(RabbitTopology.PRICE_PROCESSED);
    }

    @Test
    void theHistoryNeverContainsFutureBars() throws Exception {
        start();
        screenable.addAll(List.of("A", "B"));
        List<Instant> currentTimes = new ArrayList<>();
        decision = ctx -> {
            currentTimes.add(ctx.current().time());
            assertThat(ctx.bars()).allSatisfy(b -> assertThat(b.time()).isBeforeOrEqualTo(ctx.current().time()));
            return Signal.HOLD;
        };

        for (int day = 0; day < 5; day++) {
            screenerLatest.clear();
            deliver(Bars.bar("A", day, 10 + day, 1));
            Instant now = Bars.bar("A", day, 0, 1).time();
            assertThat(screenerLatest).allSatisfy(t -> assertThat(t).isBeforeOrEqualTo(now));
            deliver(Bars.bar("B", day, 20 + day, 1));
        }

        assertThat(currentTimes).isSorted();
        assertThat(engine().history("A")).hasSize(5);
    }

    @Test
    void ordersAreSizedFromCashAndCashFollowsTheResult() throws Exception {
        start();
        int qty = buyA();

        assertThat(qty).isEqualTo(20);                        // 0.2 x 10,000 / 100
        assertThat(engine().cash()).isEqualTo(BALANCE - 2_000);
        OrderMessage buy = orders().get(0);
        assertThat(buy.orderId()).isEqualTo(OrderMessage.orderId(S, "A", Bars.bar("A", 0, 0, 1).time(), OrderSide.BUY));
        assertThat(buy.price()).isEqualTo(100);
    }

    @Test
    void aRejectedOrderChangesNoPositionButStillFinishesTheBar() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;
        long tag = deliver(Bars.bar("A", 0, 100, 1));

        registry.onTradeResult(result(orders().get(0), TradeStatus.REJECTED, BALANCE));

        assertThat(engine().positions()).isEmpty();
        assertThat(engine().cash()).isEqualTo(BALANCE);
        assertThat(acks).containsExactly(tag);
    }

    @Test
    void aResultForAnUnknownOrderIsIgnored() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;
        deliver(Bars.bar("A", 0, 100, 1));
        OrderMessage real = orders().get(0);

        registry.onTradeResult(new Trade("x", "someone-else", S, OrderSide.BUY, "A", 1, 1, real.simTime(),
                TradeStatus.FILLED, 0));

        assertThat(acks).isEmpty();
        assertThat(engine().cash()).isEqualTo(BALANCE);
        assertThat(engine().awaitingResults()).containsExactly(real.orderId());
    }

    @Test
    void aBuyTooSmallForOneShareSendsNoOrder() throws Exception {
        start();
        screenable.add("A");
        decision = ctx -> Signal.BUY;
        long tag = deliver(Bars.bar("A", 0, 5_000, 1));      // 0.2 x 10,000 / 5,000 = 0.4 shares
        assertThat(orders()).isEmpty();
        assertThat(acks).containsExactly(tag);
    }

    @Test
    void aRepeatedBarIsSkippedWithoutMovingThePrice() throws Exception {
        start();
        PriceBar bar = Bars.bar("A", 0, 100, 1);
        deliver(bar);
        int before = published.size();

        long tag = deliver(bar);

        assertThat(acks).contains(tag);
        assertThat(published).hasSize(before);
    }

    @Test
    void aBarBeforeItsSessionIsHeldThenProcessed() throws Exception {
        screenable.add("A");
        long tag = deliver(Bars.bar("A", 0, 100, 1));
        assertThat(acks).isEmpty();
        assertThat(feed.isHeld()).isTrue();

        start();

        assertThat(decided).hasSize(1);
        assertThat(acks).containsExactly(tag);
    }

    @Test
    void aSessionWithAnInvalidStrategyIsSkippedNotBlocking() throws Exception {
        long held = deliver("bad1", Bars.bar("A", 0, 100, 1));
        registry.onSessionStarted(session("bad1", "bad"));
        assertThat(acks).containsExactly(held);

        long next = deliver("bad1", Bars.bar("A", 1, 100, 1));
        assertThat(acks).containsExactly(held, next);
        assertThat(registry.isAbandoned("bad1")).isTrue();
    }

    @Test
    void aBarWhoseSessionNeverStartsIsSkippedAfterTheTimeout() throws Exception {
        registry = registry(Duration.ofMillis(50));
        long tag = deliver("ghost", Bars.bar("A", 0, 100, 1));
        assertThat(acks).isEmpty();

        await(() -> acks.size() == 1);
        assertThat(acks).containsExactly(tag);

        long next = deliver("ghost", Bars.bar("A", 1, 100, 1));
        assertThat(acks).containsExactly(tag, next);          // later bars no longer wait
    }

    @Test
    void candidatesArePublishedForTheDashboard() throws Exception {
        start();
        screenable.add("B");
        deliver(Bars.bar("A", 0, 10, 1));
        deliver(Bars.bar("B", 0, 10, 1));

        List<CandidatesMessage> lists = published.stream()
                .filter(p -> p.key().equals(RabbitTopology.SCREENING_CANDIDATES))
                .map(p -> (CandidatesMessage) p.message()).toList();
        assertThat(lists).hasSize(2);
        assertThat(lists.get(1).candidates()).extracting(c -> c.ticker()).containsExactly("B");
        assertThat(lists.get(1).sessionId()).isEqualTo(S);
    }

    @Test
    void sessionsAreIndependent() throws Exception {
        start();
        registry.onSessionStarted(session("s2", "stub"));
        screenable.add("A");
        decision = ctx -> Signal.HOLD;

        deliver(S, Bars.bar("A", 0, 10, 1));
        deliver("s2", Bars.bar("A", 0, 99, 1));

        assertThat(registry.engine(S).history("A")).extracting(PriceBar::close).containsExactly(10.0);
        assertThat(registry.engine("s2").history("A")).extracting(PriceBar::close).containsExactly(99.0);
    }
}
