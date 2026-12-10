package edu.stocksim.shared.failure;

import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FailSessionRecovererTest {

    static final Instant T = Instant.parse("2024-01-02T00:00:00Z");

    final List<SessionFailedMessage> published = new ArrayList<>();
    final MessagePublisher publisher = (key, msg) -> {
        assertThat(key).isEqualTo(RabbitTopology.SESSION_FAILED);
        published.add((SessionFailedMessage) msg);
    };
    final FailSessionRecoverer recoverer =
            new FailSessionRecoverer(new SessionFailureReporter(publisher, "api-portfolio-service"));

    static Message message(String routingKey, String queue, Object body) throws Exception {
        MessageProperties p = new MessageProperties();
        p.setReceivedRoutingKey(routingKey);
        p.setConsumerQueue(queue);
        return new Message(Json.mapper().writeValueAsBytes(body), p);
    }

    @Test
    void aMessageThatFailedEveryRetryFailsItsSessionWithTheCause() throws Exception {
        recoverer.recover(message(RabbitTopology.TRADE_ORDERS, RabbitTopology.Q_PORTFOLIO_ORDERS,
                java.util.Map.of("sessionId", "s1", "orderId", "o1")), new IllegalStateException("db down"));

        assertThat(published).singleElement().satisfies(f -> {
            assertThat(f.sessionId()).isEqualTo("s1");
            assertThat(f.service()).isEqualTo("api-portfolio-service");
            assertThat(f.reason()).contains("could not handle trade.orders on portfolio.orders", "db down");
        });
    }

    @Test
    void aFailureThatCouldNotBeRecordedIsPublishedAgainUnchangedNotWrapped() throws Exception {
        SessionFailedMessage original = new SessionFailedMessage("s1", "trading-service", "strategy threw", T);

        recoverer.recover(message(RabbitTopology.SESSION_FAILED, RabbitTopology.Q_PORTFOLIO_FAILURES, original),
                new IllegalStateException("db down"));

        assertThat(published).containsExactly(original);
    }

    @Test
    void aMessageWithNoSessionIsLoggedNotPublished() throws Exception {
        recoverer.recover(message(RabbitTopology.TRADE_ORDERS, RabbitTopology.Q_PORTFOLIO_ORDERS,
                java.util.Map.of("orderId", "o1")), new IllegalStateException("x"));
        assertThat(published).isEmpty();
    }
}
