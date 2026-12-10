package edu.stocksim.shared.messaging;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messages.SessionFailedMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every payload that goes over RabbitMQ, through the real {@link Json#messageConverter()}:
 * toMessage (as RabbitTemplate does, which sets the {@code __TypeId__} header), then
 * fromMessage WITHOUT an inferred type. That is the path a listener taking a raw
 * {@code Message} uses, and where the trusted-packages check applies.
 */
class MessageConverterTest {

    static final Instant T = Instant.parse("2024-01-02T05:00:00Z");

    static Stream<Object> everyMessagePayload() {
        PriceBar bar = new PriceBar("AAPL", T, BarInterval.DAY_1, 1, 2, 0.5, 1.5, 1000);
        Rules rules = new Rules(new RuleSpec("PRICE_DROP", Map.of("pct", 2.0), null),
                new RuleSpec("OR", null, List.of(new RuleSpec("MOMENTUM_BELOW", Map.of("period", 5.0), null))));
        return Stream.of(
                new SessionConfig("s1", TradingMode.HISTORICAL, TradingIntent.SHORT_TERM, BarInterval.DAY_1,
                        List.of("AAPL"), T, T.plusSeconds(86_400), 10_000, "custom", rules),      // session.started
                new BarMessage("s1", bar),                                                     // market.bars
                new CandidatesMessage("s1", T, List.of(new StockCandidate("AAPL", 0.5))),       // screening.candidates
                new OrderMessage("s1|AAPL|" + T + "|BUY", "s1", OrderSide.BUY, "AAPL", 3, 1.5, T), // trade.orders
                new PriceProcessedMessage("s1", "AAPL", T, 1.5),                               // price.processed
                new Trade("t1", "o1", "s1", OrderSide.BUY, "AAPL", 3, 1.5, T, TradeStatus.FILLED, 9_995.5), // trade.result
                new SessionFailedMessage("s1", "trading-service", "boom", T));                 // session.failed
    }

    @ParameterizedTest
    @MethodSource("everyMessagePayload")
    void roundTripsUsingOnlyTheTypeHeader(Object payload) {
        MessageConverter converter = Json.messageConverter();
        Message message = converter.toMessage(payload, new MessageProperties());

        assertThat(message.getMessageProperties().getHeaders().get("__TypeId__"))
                .isEqualTo(payload.getClass().getName());
        assertThat(converter.fromMessage(message)).isEqualTo(payload);
    }

    /** Not every class is trusted: a type header naming something outside our packages is refused. */
    @Test
    void refusesTypesOutsideOurPackages() {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setHeader("__TypeId__", "java.net.URL");
        Message message = new Message("\"http://example.com\"".getBytes(), props);

        assertThatThrownBy(() -> Json.messageConverter().fromMessage(message))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'java.net.URL' is not in the trusted packages");
    }
}
