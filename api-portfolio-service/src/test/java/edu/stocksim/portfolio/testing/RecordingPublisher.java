package edu.stocksim.portfolio.testing;

import edu.stocksim.shared.messaging.MessagePublisher;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records every publish. */
public class RecordingPublisher implements MessagePublisher {

    public record Published(String key, Object message) {
    }

    public final List<Published> published = new CopyOnWriteArrayList<>();

    @Override
    public void publish(String routingKey, Object message) {
        published.add(new Published(routingKey, message));
    }

    public List<Object> messages(String key) {
        return published.stream().filter(p -> p.key().equals(key)).map(Published::message).toList();
    }
}
