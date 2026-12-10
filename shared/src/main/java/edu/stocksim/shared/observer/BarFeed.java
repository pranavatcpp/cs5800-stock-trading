package edu.stocksim.shared.observer;

import com.rabbitmq.client.Channel;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.failure.FailSessionRecoverer;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messaging.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * OBSERVER (Subject). Listens on the {@code market.bars} queue (prefetch 1, manual ack)
 * and notifies its observers of each bar.
 *
 * <p>Ack rules: <b>only BarFeed acks, and exactly once per bar.</b>
 * <ul>
 *   <li>After notifying, it acks unless an observer called {@link #hold()}.</li>
 *   <li>{@link #release()} acks only if the bar is held and not yet acked.
 *       On a HOLD signal, finishBar() → release() therefore does nothing.</li>
 *   <li>It keeps the delivery's {@link Channel}, because release() usually runs on the
 *       trade-result consumer's thread, but the ack must go to the bars channel.</li>
 * </ul>
 * While a bar is unacked RabbitMQ sends no next bar: the queue is the simulation clock.
 *
 * <p>Observers are notified without holding this object's lock, so release() from
 * another thread cannot deadlock against an observer's own lock.
 *
 * <p>Failures are loud, never silent: if a bar cannot be read or an observer throws, the
 * failure handler is told which session the bar belonged to (read from the raw JSON when
 * the bar itself cannot be parsed), so that session is stopped and its error shown. The bar
 * is then acked even if it was held, so a failed bar never blocks the queue.
 */
public class BarFeed implements ChannelAwareMessageListener {

    private static final Logger log = LoggerFactory.getLogger(BarFeed.class);

    private final List<BarObserver> observers = new CopyOnWriteArrayList<>();
    private volatile BiConsumer<String, RuntimeException> failureHandler =
            (sessionId, e) -> log.error("Bar for session {} failed and no failure handler is set", sessionId, e);

    // State of the current delivery, guarded by "this".
    private Channel channel;
    private long currentDelivery;
    private boolean inFlight;
    private boolean held;
    private boolean acked;

    public void subscribe(BarObserver o) {
        observers.add(o);
    }

    /** Called with (sessionId, error) when a bar cannot be read or an observer throws. */
    public void onFailure(BiConsumer<String, RuntimeException> handler) {
        this.failureHandler = handler;
    }

    @Override
    public void onMessage(Message msg, Channel channel) {
        synchronized (this) {
            this.channel = channel;
            this.currentDelivery = msg.getMessageProperties().getDeliveryTag();
            this.inFlight = true;
            this.held = false;
            this.acked = false;
        }
        boolean failed = false;
        try {
            BarMessage bm = Json.read(msg.getBody(), BarMessage.class);
            notifyObservers(bm.sessionId(), bm.bar());
        } catch (RuntimeException e) {
            failed = true;
            reportFailure(msg.getBody(), e);
        }
        synchronized (this) {
            if (failed || !held) {
                ack();   // a failed bar is always acked, even if held, so it cannot block the queue
            }
        }
    }

    private void reportFailure(byte[] body, RuntimeException e) {
        String sessionId = FailSessionRecoverer.sessionIdOf(body);
        if (sessionId == null) {
            log.error("Dropping a bar that names no session (delivery {}): {}", currentDelivery,
                    new String(body, java.nio.charset.StandardCharsets.UTF_8), e);
            return;
        }
        try {
            failureHandler.accept(sessionId, e);
        } catch (RuntimeException handlerError) {
            log.error("Failure handler threw for session {}", sessionId, handlerError);
        }
    }

    /** Keeps the current bar unacked until {@link #release()}. No effect outside a delivery. */
    public synchronized void hold() {
        if (inFlight && !acked) {
            held = true;
        }
    }

    /** Acks a held bar. Safe to call more than once, from any thread, and on a HOLD bar. */
    public synchronized void release() {
        if (held && !acked) {
            ack();
        }
    }

    public synchronized boolean isHeld() {
        return held && !acked;
    }

    private void notifyObservers(String sessionId, PriceBar bar) {
        for (BarObserver o : observers) {
            o.onBar(sessionId, bar);
        }
    }

    /** Caller holds the lock. */
    private void ack() {
        if (!inFlight || acked) {
            return;
        }
        try {
            channel.basicAck(currentDelivery, false);
        } catch (IOException e) {
            throw new UncheckedIOException("Ack failed for delivery " + currentDelivery, e);
        }
        acked = true;
        held = false;
        inFlight = false;
    }
}
