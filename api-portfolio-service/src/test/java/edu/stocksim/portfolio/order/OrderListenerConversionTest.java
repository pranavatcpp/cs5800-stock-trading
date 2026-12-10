package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.portfolio.testing.InMemoryTradeRepository;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.listener.adapter.HandlerAdapter;
import org.springframework.amqp.rabbit.listener.adapter.MessagingMessageListenerAdapter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.messaging.handler.annotation.support.DefaultMessageHandlerMethodFactory;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OrderExecutor#onMessage} takes a raw {@code Message}, so Spring cannot infer the
 * payload type and the converter falls back to the {@code __TypeId__} header, where the
 * trusted-packages check applies. This drives that exact path: RabbitTemplate's converter
 * writes the message, and Spring's {@code @RabbitListener} adapter delivers it.
 */
class OrderListenerConversionTest {

    static final Instant T = Instant.parse("2024-01-02T05:00:00Z");

    final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
    final InMemoryTradeRepository trades = new InMemoryTradeRepository();
    final PerformanceTracker tracker = new PerformanceTracker(portfolios);
    final OrderExecutor executor = new OrderExecutor(portfolios, trades, tracker, TransactionOperations.withoutTransaction());
    final MessageConverter converter = Json.messageConverter();
    MessagingMessageListenerAdapter listener;

    @BeforeEach
    void setUp() throws Exception {
        portfolios.create(new SessionConfig("s1", TradingMode.HISTORICAL, TradingIntent.SHORT_TERM, BarInterval.DAY_1,
                List.of("AAPL"), T, T.plusSeconds(86_400), 10_000, "momentum", null));

        // What Spring builds for @RabbitListener(queues = portfolio.orders) on OrderExecutor.onMessage.
        Method onMessage = OrderExecutor.class.getMethod("onMessage", Message.class);
        DefaultMessageHandlerMethodFactory factory = new DefaultMessageHandlerMethodFactory();
        factory.afterPropertiesSet();
        listener = new MessagingMessageListenerAdapter(executor, onMessage, false, null);
        listener.setHandlerAdapter(new HandlerAdapter(factory.createInvocableHandlerMethod(executor, onMessage)));
        listener.setMessageConverter(converter);
    }

    /** As Trading's RabbitTemplate sends it: converter-written body and type header, routed by key. */
    Message sent(String routingKey, Object payload) {
        Message m = converter.toMessage(payload, new MessageProperties());
        m.getMessageProperties().setReceivedRoutingKey(routingKey);
        m.getMessageProperties().setConsumerQueue(RabbitTopology.Q_PORTFOLIO_ORDERS);
        return m;
    }

    @Test
    void anOrderFromTradingIsConvertedAndExecuted() throws Exception {
        listener.onMessage(sent(RabbitTopology.TRADE_ORDERS,
                new OrderMessage("o1", "s1", OrderSide.BUY, "AAPL", 10, 100, T)), null);

        assertThat(trades.findByOrderId("o1").status()).isEqualTo(TradeStatus.FILLED);
        assertThat(portfolios.load("s1").cash()).isEqualTo(9_000);
    }

    @Test
    void aProcessedPriceFromTradingIsConvertedAndRecorded() throws Exception {
        listener.onMessage(sent(RabbitTopology.PRICE_PROCESSED, new PriceProcessedMessage("s1", "AAPL", T, 123.4)), null);

        assertThat(tracker.latestPrice("s1", "AAPL")).isEqualTo(123.4);
    }
}
