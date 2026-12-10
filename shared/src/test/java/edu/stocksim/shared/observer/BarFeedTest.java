package edu.stocksim.shared.observer;

import com.rabbitmq.client.Channel;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messaging.Json;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BarFeedTest {

    /** A Channel that only records basicAck delivery tags. */
    static final class AckRecorder {
        final List<Long> acks = new CopyOnWriteArrayList<>();
        final Channel channel = (Channel) Proxy.newProxyInstance(
                Channel.class.getClassLoader(), new Class<?>[]{Channel.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("basicAck")) {
                        acks.add((Long) args[0]);
                    }
                    return null;
                });
    }

    private static Message bar(long tag) throws Exception {
        PriceBar b = new PriceBar("AAPL", Instant.parse("2024-01-02T00:00:00Z"),
                BarInterval.DAY_1, 1, 2, 0.5, 1.5, 1000);
        MessageProperties p = new MessageProperties();
        p.setDeliveryTag(tag);
        return new Message(Json.mapper().writeValueAsBytes(new BarMessage("s1", b)), p);
    }

    @Test
    void notifiesObserversWithSessionAndBar() throws Exception {
        BarFeed feed = new BarFeed();
        List<String> seen = new CopyOnWriteArrayList<>();
        feed.subscribe((session, b) -> seen.add(session + ":" + b.ticker()));
        feed.onMessage(bar(1), new AckRecorder().channel);
        assertThat(seen).containsExactly("s1:AAPL");
    }

    @Test
    void acksOnceWhenNotHeld() throws Exception {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.subscribe((s, b) -> { });
        feed.onMessage(bar(7), ch.channel);
        assertThat(ch.acks).containsExactly(7L);
    }

    @Test
    void holdBarIsAckedExactlyOnceEvenIfReleaseIsCalled() throws Exception {
        // HOLD signal: the engine calls finishBar() -> release() inside onBar, without hold().
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.subscribe((s, b) -> feed.release());
        feed.onMessage(bar(3), ch.channel);
        feed.release();
        assertThat(ch.acks).containsExactly(3L);
    }

    @Test
    void heldBarIsAckedOnlyOnRelease() throws Exception {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.subscribe((s, b) -> feed.hold());
        feed.onMessage(bar(5), ch.channel);
        assertThat(ch.acks).isEmpty();
        assertThat(feed.isHeld()).isTrue();

        feed.release();
        feed.release();
        assertThat(ch.acks).containsExactly(5L);
        assertThat(feed.isHeld()).isFalse();
    }

    @Test
    void releaseFromAnotherThreadBeforeOnBarReturnsAcksOnce() throws Exception {
        // A fast trade.result: the results thread releases while the bar thread is still in onBar.
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.subscribe((s, b) -> {
            feed.hold();
            Thread t = new Thread(feed::release);
            t.start();
            try {
                t.join(TimeUnit.SECONDS.toMillis(2));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        feed.onMessage(bar(9), ch.channel);
        assertThat(ch.acks).containsExactly(9L);
    }

    @Test
    void holdOutsideADeliveryDoesNothing() throws Exception {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.subscribe((s, b) -> { });
        feed.onMessage(bar(1), ch.channel);
        feed.hold();
        feed.release();
        assertThat(ch.acks).containsExactly(1L);
        assertThat(feed.isHeld()).isFalse();
    }

    @Test
    void aFailingObserverReportsTheSessionAndStillAcks() throws Exception {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        List<String> failures = new CopyOnWriteArrayList<>();
        feed.onFailure((session, e) -> failures.add(session + ":" + e.getMessage()));
        feed.subscribe((s, b) -> { throw new IllegalStateException("boom"); });
        feed.onMessage(bar(2), ch.channel);
        assertThat(failures).containsExactly("s1:boom");
        assertThat(ch.acks).containsExactly(2L);
    }

    @Test
    void aBarHeldBeforeItsObserverFailedIsStillAcked() throws Exception {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        feed.onFailure((session, e) -> { });
        feed.subscribe((s, b) -> {
            feed.hold();
            throw new IllegalStateException("boom after hold");
        });
        feed.onMessage(bar(4), ch.channel);
        assertThat(ch.acks).containsExactly(4L);
        assertThat(feed.isHeld()).isFalse();
    }

    @Test
    void anUnreadableBarStillNamesItsSessionWhenItCan() {
        AckRecorder ch = new AckRecorder();
        BarFeed feed = new BarFeed();
        List<String> failures = new CopyOnWriteArrayList<>();
        feed.onFailure((session, e) -> failures.add(session));
        MessageProperties p = new MessageProperties();
        p.setDeliveryTag(6);
        feed.onMessage(new Message("{\"sessionId\":\"s9\",\"bar\":{\"close\":\"not a number\"}}".getBytes(), p),
                ch.channel);
        assertThat(failures).containsExactly("s9");
        assertThat(ch.acks).containsExactly(6L);
    }
}
