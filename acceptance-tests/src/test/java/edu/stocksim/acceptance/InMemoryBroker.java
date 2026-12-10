package edu.stocksim.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.rabbitmq.client.Channel;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import edu.stocksim.shared.observer.BarFeed;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A deterministic, single-threaded stand-in for RabbitMQ with the rules the design relies on:
 * <ul>
 *   <li>one topic exchange, the real bindings from {@link RabbitTopology};</li>
 *   <li>each queue is FIFO; messages are JSON bytes, as on the wire;</li>
 *   <li>{@code trading.bars} is prefetch 1 with manual ack: the next bar is delivered only
 *       after the previous one was acked.</li>
 *   <li>a consumer that throws hands the message to its service's recoverer, as Spring does
 *       once a listener's retries are exhausted.</li>
 * </ul>
 * {@link #pump()} delivers messages round-robin across queues until nothing can move.
 */
public class InMemoryBroker implements MessagePublisher {

    record Delivery(String routingKey, byte[] body) {
    }

    record Published(String routingKey, Object message) {
    }

    private static final Map<String, List<String>> BINDINGS = Map.of(
            RabbitTopology.SESSION_STARTED, List.of(RabbitTopology.Q_MD_SESSION, RabbitTopology.Q_TRADING_SESSION),
            RabbitTopology.MARKET_BARS, List.of(RabbitTopology.Q_TRADING_BARS),
            RabbitTopology.TRADE_RESULT, List.of(RabbitTopology.Q_TRADING_RESULTS),
            RabbitTopology.TRADE_ORDERS, List.of(RabbitTopology.Q_PORTFOLIO_ORDERS),
            RabbitTopology.PRICE_PROCESSED, List.of(RabbitTopology.Q_PORTFOLIO_ORDERS),
            RabbitTopology.SCREENING_CANDIDATES, List.of(RabbitTopology.Q_PORTFOLIO_CANDIDATES),
            RabbitTopology.SESSION_FAILED, List.of(RabbitTopology.Q_MD_FAILURES, RabbitTopology.Q_TRADING_FAILURES,
                    RabbitTopology.Q_PORTFOLIO_FAILURES));

    private final Map<String, Deque<Delivery>> queues = new LinkedHashMap<>();
    private final Map<String, Consumer<Message>> consumers = new LinkedHashMap<>();
    private final List<Published> log = new ArrayList<>();

    private final java.util.Set<String> paused = new java.util.HashSet<>();
    private BarFeed barListener;
    private boolean barUnacked;
    private long nextTag = 1;
    private long barsAcked;

    private final Channel barChannel = (Channel) Proxy.newProxyInstance(Channel.class.getClassLoader(),
            new Class<?>[]{Channel.class}, (proxy, method, args) -> {
                if (method.getName().equals("basicAck")) {
                    if (!barUnacked) {
                        throw new IllegalStateException("PRECONDITION_FAILED: unknown delivery tag " + args[0]);
                    }
                    barUnacked = false;
                    barsAcked++;
                }
                return null;
            });

    public InMemoryBroker() {
        for (String q : List.of(RabbitTopology.Q_MD_SESSION, RabbitTopology.Q_TRADING_SESSION,
                RabbitTopology.Q_TRADING_RESULTS, RabbitTopology.Q_PORTFOLIO_ORDERS,
                RabbitTopology.Q_PORTFOLIO_CANDIDATES, RabbitTopology.Q_TRADING_BARS, RabbitTopology.Q_MD_FAILURES,
                RabbitTopology.Q_TRADING_FAILURES, RabbitTopology.Q_PORTFOLIO_FAILURES)) {
            queues.put(q, new ArrayDeque<>());
        }
    }

    /** An auto-ack consumer (a {@code @RabbitListener}); if it throws, {@code recoverer} gets the message. */
    public void consume(String queue, Consumer<Message> handler, MessageRecoverer recoverer) {
        consumers.put(queue, m -> {
            try {
                handler.accept(m);
            } catch (RuntimeException e) {
                recoverer.recover(m, e);
            }
        });
    }

    /** The manual-ack, prefetch-1 bar consumer. */
    public void consumeBars(BarFeed listener) {
        barListener = listener;
    }

    @Override
    public void publish(String routingKey, Object message) {
        byte[] body;
        try {
            body = Json.mapper().writeValueAsBytes(message);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
        log.add(new Published(routingKey, Json.read(body, message.getClass())));
        for (String q : BINDINGS.getOrDefault(routingKey, List.of())) {
            queues.get(q).add(new Delivery(routingKey, body));
        }
    }

    /** Delivers until no queue can move. */
    public void pump() {
        pumpUntil(() -> false);
    }

    /** Delivers one message at a time until {@code stop} is true or nothing can move. */
    public void pumpUntil(BooleanSupplier stop) {
        pumpEach(() -> { }, stop);
    }

    /** Runs {@code afterEach} after every single delivery, so tests can check invariants mid-run. */
    public void pumpEach(Runnable afterEach, BooleanSupplier stop) {
        int guard = 0;
        boolean moved = true;
        while (moved && !stop.getAsBoolean()) {
            moved = false;
            for (Map.Entry<String, Deque<Delivery>> e : queues.entrySet()) {
                if (stop.getAsBoolean()) {
                    return;
                }
                if (deliverOne(e.getKey(), e.getValue())) {
                    moved = true;
                    afterEach.run();
                }
            }
            if (++guard > 1_000_000) {
                throw new IllegalStateException("broker did not settle");
            }
        }
    }

    /** Stops delivering from {@code queue} (as if its consumer were slow) until {@link #resume}. */
    public void pause(String queue) {
        paused.add(queue);
    }

    public void resume(String queue) {
        paused.remove(queue);
    }

    private boolean deliverOne(String queue, Deque<Delivery> q) {
        if (q.isEmpty() || paused.contains(queue)) {
            return false;
        }
        if (queue.equals(RabbitTopology.Q_TRADING_BARS)) {
            if (barUnacked || barListener == null) {
                return false;   // prefetch 1: RabbitMQ holds the next bar back
            }
            Delivery d = q.poll();
            barUnacked = true;
            barListener.onMessage(message(queue, d, nextTag++), barChannel);
            return true;
        }
        Consumer<Message> c = consumers.get(queue);
        if (c == null) {
            return false;
        }
        c.accept(message(queue, q.poll(), nextTag++));
        return true;
    }

    private static Message message(String queue, Delivery d, long tag) {
        MessageProperties p = new MessageProperties();
        p.setReceivedRoutingKey(d.routingKey());
        p.setConsumerQueue(queue);
        p.setDeliveryTag(tag);
        return new Message(d.body(), p);
    }

    // ----- inspection -----

    public boolean isBarUnacked() {
        return barUnacked;
    }

    public long barsAcked() {
        return barsAcked;
    }

    public int pending(String queue) {
        return queues.get(queue).size();
    }

    /** The body of the next queued message on {@code queue}, or null. */
    public <T> T peek(String queue, Class<T> type) {
        Delivery d = queues.get(queue).peek();
        return d == null ? null : Json.read(d.body(), type);
    }

    /** Every message ever published with this routing key, in order. */
    @SuppressWarnings("unchecked")
    public <T> List<T> published(String routingKey, Class<T> type) {
        return log.stream().filter(p -> p.routingKey().equals(routingKey)).map(p -> (T) p.message()).toList();
    }
}
