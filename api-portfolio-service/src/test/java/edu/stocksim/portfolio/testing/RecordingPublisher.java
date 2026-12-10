package edu.stocksim.portfolio.testing;

import edu.stocksim.shared.messaging.MessagePublisher;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records every publish. */
public class RecordingPublisher implements MessagePublisher {

    public record Published(String key, Object message) {
    }

    public final List<Published> published = new CopyOnWriteArrayList<>();
    /** Routing keys whose publish throws, as if the broker were unreachable. */
    public final java.util.Set<String> failOn = new java.util.concurrent.CopyOnWriteArraySet<>();

    @Override
    public void publish(String routingKey, Object message) {
        if (failOn.contains(routingKey)) {
            throw new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException("Connection refused"));
        }
        published.add(new Published(routingKey, message));
    }

    public List<Object> messages(String key) {
        return published.stream().filter(p -> p.key().equals(key)).map(Published::message).toList();
    }
}
