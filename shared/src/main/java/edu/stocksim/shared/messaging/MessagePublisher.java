package edu.stocksim.shared.messaging;

/** Publishes a message to the {@code trading} exchange under a routing key. */
public interface MessagePublisher {
    void publish(String routingKey, Object message);
}
