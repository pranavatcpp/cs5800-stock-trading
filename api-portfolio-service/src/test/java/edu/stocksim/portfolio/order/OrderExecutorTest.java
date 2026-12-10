package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.portfolio.testing.InMemoryTradeRepository;
import edu.stocksim.portfolio.testing.RecordingPublisher;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.TradeObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** COMMAND Invoker + OBSERVER Subject. */
class OrderExecutorTest {

    static final Instant T = Instant.parse("2024-01-02T00:00:00Z");

    final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
    final InMemoryTradeRepository trades = new InMemoryTradeRepository();
    final PerformanceTracker tracker = new PerformanceTracker(portfolios);
    final RecordingPublisher publisher = new RecordingPublisher();
    final List<Trade> observed = new ArrayList<>();
    final OrderExecutor executor = new OrderExecutor(portfolios, trades, tracker, TransactionOperations.withoutTransaction());

    @BeforeEach
    void setUp() {
        portfolios.create(new SessionConfig("s1", TradingMode.HISTORICAL, TradingIntent.SHORT_TERM, BarInterval.DAY_1,
                List.of("AAPL"), T, T.plusSeconds(86_400 * 30), 10_000, "momentum", null));
        executor.addObserver(new TradeResultPublisher(publisher));
        executor.addObserver(new TradeLogger());
        executor.addObserver(observed::add);
    }

    static Message message(String routingKey, Object body) throws Exception {
        MessageProperties props = new MessageProperties();
        props.setReceivedRoutingKey(routingKey);
        return new Message(Json.mapper().writeValueAsBytes(body), props);
    }

    static OrderMessage order(String id, OrderSide side, int qty, double price) {
        return new OrderMessage(id, "s1", side, "AAPL", qty, price, T);
    }

    @Test
    void executesAnOrderMessageAndSavesPortfolioAndTradeTogether() throws Exception {
        executor.onMessage(message(RabbitTopology.TRADE_ORDERS, order("o1", OrderSide.BUY, 10, 100)));

        assertThat(portfolios.load("s1").cash()).isEqualTo(9_000);
        assertThat(portfolios.load("s1").positions().get("AAPL").quantity()).isEqualTo(10);
        assertThat(trades.findByOrderId("o1").status()).isEqualTo(TradeStatus.FILLED);
    }

    @Test
    void observersAreNotifiedAndTheResultIsSentBack() {
        executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 10, 100)));

        assertThat(observed).hasSize(1);
        assertThat(publisher.messages(RabbitTopology.TRADE_RESULT)).singleElement()
                .isInstanceOfSatisfying(Trade.class, t -> {
                    assertThat(t.orderId()).isEqualTo("o1");
                    assertThat(t.cashAfter()).isEqualTo(9_000);
                });
    }

    @Test
    void aDuplicateOrderIdIsNotExecutedTwiceButItsResultIsResent() {
        TradeOrder o = TradeOrder.from(order("o1", OrderSide.BUY, 10, 100));
        Trade first = executor.execute(o);
        Trade again = executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 10, 100)));

        assertThat(again).isEqualTo(first);
        assertThat(trades.count()).isEqualTo(1);
        assertThat(portfolios.load("s1").cash()).isEqualTo(9_000);
        assertThat(portfolios.load("s1").positions().get("AAPL").quantity()).isEqualTo(10);
        assertThat(publisher.messages(RabbitTopology.TRADE_RESULT)).hasSize(2);   // waiting Trading never stuck
    }

    @Test
    void aRedeliveredSellChangesCashAndHoldingsOnlyOnce() throws Exception {
        executor.execute(TradeOrder.from(order("b1", OrderSide.BUY, 10, 100)));
        Message sell = message(RabbitTopology.TRADE_ORDERS, order("s1", OrderSide.SELL, 10, 120));

        executor.onMessage(sell);
        executor.onMessage(sell);   // RabbitMQ redelivery of the same message

        assertThat(portfolios.load("s1").cash()).isEqualTo(10_200);
        assertThat(portfolios.load("s1").positions()).isEmpty();
        assertThat(portfolios.load("s1").realizedPnl()).isEqualTo(200);
        assertThat(trades.count()).isEqualTo(2);
    }

    @Test
    void anOrderQueuedWhenItsSessionFailedIsRejectedAndCompletedTradesAreKept() {
        Trade before = executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 10, 100)));
        portfolios.markFailed(new edu.stocksim.shared.messages.SessionFailedMessage("s1", "trading-service", "boom", T));

        Trade after = executor.execute(TradeOrder.from(order("o2", OrderSide.BUY, 5, 100)));

        assertThat(after.status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(after.cashAfter()).isEqualTo(9_000);
        assertThat(portfolios.load("s1").cash()).isEqualTo(9_000);                 // unchanged
        assertThat(portfolios.load("s1").positions().get("AAPL").quantity()).isEqualTo(10);
        assertThat(trades.findBySession("s1")).containsExactly(before, after);     // completed trade kept
        assertThat(publisher.messages(RabbitTopology.TRADE_RESULT)).containsExactly(before, after);

        // A redelivery of the trade completed before the failure still re-sends its stored result.
        assertThat(executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 10, 100)))).isEqualTo(before);
        assertThat(portfolios.load("s1").cash()).isEqualTo(9_000);
    }

    @Test
    void rejectedOrdersAreRecordedAndReported() {
        Trade t = executor.execute(TradeOrder.from(order("o1", OrderSide.SELL, 1, 100)));

        assertThat(t.status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(trades.findBySession("s1")).containsExactly(t);
        assertThat(publisher.messages(RabbitTopology.TRADE_RESULT)).containsExactly(t);
    }

    @Test
    void anOrderForAnUnknownSessionIsRejectedWithoutTouchingAnything() {
        Trade t = executor.execute(new BuyOrder("o9", "nope", "AAPL", 1, 1, T));
        assertThat(t.status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(trades.count()).isZero();
    }

    @Test
    void priceMessagesOnTheSameQueueUpdateTheValuation() throws Exception {
        executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 10, 100)));
        executor.onMessage(message(RabbitTopology.PRICE_PROCESSED, new PriceProcessedMessage("s1", "AAPL", T, 120)));

        assertThat(tracker.latestPrice("s1", "AAPL")).isEqualTo(120);
        assertThat(tracker.report("s1").equity()).isEqualTo(9_000 + 1_200);
        assertThat(observed).hasSize(1);                                      // a price is not a trade
    }

    @Test
    void cashNeverGoesNegativeAcrossManyOrders() {
        for (int i = 0; i < 20; i++) {
            executor.execute(TradeOrder.from(order("b" + i, OrderSide.BUY, 7, 333)));
        }
        assertThat(portfolios.load("s1").cash()).isGreaterThanOrEqualTo(0);
        assertThat(trades.findBySession("s1")).filteredOn(t -> t.status() == TradeStatus.FILLED).hasSize(4);
    }

    @Test
    void anObserverCanBeAnyTradeObserver() {
        List<String> seen = new ArrayList<>();
        TradeObserver custom = t -> seen.add(t.orderId());
        executor.addObserver(custom);
        executor.execute(TradeOrder.from(order("o1", OrderSide.BUY, 1, 1)));
        assertThat(seen).containsExactly("o1");
    }
}
