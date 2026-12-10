package edu.stocksim.shared.messaging;

import org.springframework.amqp.rabbit.core.RabbitTemplate;

/** {@link MessagePublisher} over RabbitMQ. The template should use {@link Json#messageConverter()}. */
public class RabbitMqPublisher implements MessagePublisher {

    private final RabbitTemplate template;
    private final String exchange;

    public RabbitMqPublisher(RabbitTemplate template) {
        this(template, RabbitTopology.EXCHANGE);
    }

    public RabbitMqPublisher(RabbitTemplate template, String exchange) {
        this.template = template;
        this.exchange = exchange;
    }

    @Override
    public void publish(String routingKey, Object message) {
        template.convertAndSend(exchange, routingKey, message);
    }
}
