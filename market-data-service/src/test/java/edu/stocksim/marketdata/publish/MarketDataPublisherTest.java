package edu.stocksim.marketdata.publish;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.BarMessage;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MarketDataPublisherTest {

    static final Instant D1 = Instant.parse("2024-01-02T05:00:00Z");
    static final Instant D2 = Instant.parse("2024-01-03T05:00:00Z");
    static final Instant D3 = Instant.parse("2024-01-04T05:00:00Z");

    static PriceBar bar(String t, Instant time, double close) {
        return new PriceBar(t, time, BarInterval.DAY_1, close, close, close, close, 1000);
    }

    /** Per-ticker canned bars; a ticker named FAIL throws (live too, while liveDown). */
    static final class FakeSource implements MarketDataSource {
        final Map<String, List<PriceBar>> bars = new HashMap<>();
        final Map<String, PriceBar> latest = new HashMap<>();
        boolean liveDown;

        @Override
        public List<PriceBar> getBars(String ticker, BarInterval i, Instant f, Instant t) {
            if (ticker.equals("FAIL")) {
                throw new IllegalStateException("API down");
            }
            return bars.getOrDefault(ticker, List.of());
        }

        @Override
        public PriceBar getLatest(String ticker, BarInterval i) {
            if (liveDown) {
                throw new IllegalStateException("API timeout");
            }
            return latest.get(ticker);
        }

        @Override
        public SupportCheck supports(BarInterval i, Instant f, Instant t) {
            return SupportCheck.ok();
        }
    }

    static final class Recorder implements MessagePublisher {
        final List<String> keys = new ArrayList<>();
        final List<BarMessage> bars = new ArrayList<>();
        final List<SessionFailedMessage> failures = new ArrayList<>();
        java.util.function.Consumer<BarMessage> onBar = b -> { };

        @Override
        public void publish(String routingKey, Object message) {
            keys.add(routingKey);
            if (message instanceof BarMessage b) {
                bars.add(b);
                onBar.accept(b);
            } else {
                failures.add((SessionFailedMessage) message);
            }
        }
    }

    private final FakeSource source = new FakeSource();
    private final Recorder out = new Recorder();
    private final MarketDataPublisher publisher = new MarketDataPublisher(
            Map.of(TradingMode.HISTORICAL, source, TradingMode.LIVE, source), out,
            Runnable::run, null, Clock.systemUTC(), new SessionFailureReporter(out, "market-data-service"));

    private static SessionConfig session(String id, TradingMode mode, String... tickers) {
        return new SessionConfig(id, mode, TradingIntent.LONG_TERM, BarInterval.DAY_1, List.of(tickers),
                D1, D3, 10_000, "momentum", null);
    }

    @Test
    void replayMergesEveryTickerInTimeOrder() {
        source.bars.put("MSFT", List.of(bar("MSFT", D1, 1), bar("MSFT", D2, 2), bar("MSFT", D3, 3)));
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 10), bar("AAPL", D3, 30)));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "MSFT", "AAPL"));

        assertThat(out.keys).containsOnly(RabbitTopology.MARKET_BARS);
        assertThat(out.bars).allSatisfy(m -> assertThat(m.sessionId()).isEqualTo("s1"));
        assertThat(out.bars).extracting(m -> m.bar().ticker() + "@" + m.bar().time())
                .containsExactly("AAPL@" + D1, "MSFT@" + D1, "MSFT@" + D2, "AAPL@" + D3, "MSFT@" + D3);
    }

    @Test
    void replayNeverPublishesABarBeforeAnEarlierOne() {
        source.bars.put("A", List.of(bar("A", D3, 1)));
        source.bars.put("B", List.of(bar("B", D1, 1), bar("B", D2, 1)));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "A", "B"));

        List<Instant> times = out.bars.stream().map(m -> m.bar().time()).toList();
        assertThat(times).isSorted();
    }

    @Test
    void aTickerThatCannotBeFetchedFailsTheSessionInsteadOfBeingSkipped() {
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 10)));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "AAPL", "FAIL"));

        assertThat(out.bars).isEmpty();                       // nothing half-replayed
        assertThat(out.failures).singleElement().satisfies(f -> {
            assertThat(f.sessionId()).isEqualTo("s1");
            assertThat(f.service()).isEqualTo("market-data-service");
            assertThat(f.reason()).contains("could not fetch FAIL 1d bars", "API down");
        });
        assertThat(publisher.hasFailed("s1")).isTrue();
    }

    @Test
    void aRangeWithNoBarsAtAllFailsTheSession() {
        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "AAPL", "MSFT"));

        assertThat(out.bars).isEmpty();
        assertThat(out.failures).singleElement().satisfies(f ->
                assertThat(f.reason()).contains("no 1d market data for [AAPL, MSFT]"));
    }

    @Test
    void aTickerWithNoBarsInTheRangeIsNotAnErrorWhenOthersHaveData() {
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 10)));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "AAPL", "MSFT"));

        assertThat(out.bars).hasSize(1);
        assertThat(out.failures).isEmpty();
    }

    @Test
    void aSessionThatFailsElsewhereStopsItsReplay() {
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 1), bar("AAPL", D2, 2), bar("AAPL", D3, 3)));
        out.onBar = b -> publisher.onSessionFailed(new SessionFailedMessage("s1", "trading-service", "boom", D1));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "AAPL"));

        assertThat(out.bars).hasSize(1);
        assertThat(out.failures).isEmpty();                   // not re-reported by Market Data
    }

    @Test
    void liveFailsTheSessionOnlyAfterSeveralPollsInARowFail() {
        SessionConfig s = new SessionConfig("live1", TradingMode.LIVE, TradingIntent.DAY_TRADING, BarInterval.MIN_1,
                List.of("AAPL"), null, null, 10_000, "momentum", null);   // open-ended
        Runnable poll = publisher.liveTask(s);
        source.latest.put("AAPL", bar("AAPL", D1, 10));
        source.liveDown = true;

        for (int i = 1; i < MarketDataPublisher.MAX_LIVE_FAILURES; i++) {
            poll.run();
        }
        assertThat(out.failures).isEmpty();                   // a blip is retried
        source.liveDown = false;
        poll.run();                                           // a success resets the count
        source.liveDown = true;
        for (int i = 1; i < MarketDataPublisher.MAX_LIVE_FAILURES; i++) {
            poll.run();
        }
        assertThat(out.failures).isEmpty();

        poll.run();

        assertThat(out.failures).singleElement().satisfies(f ->
                assertThat(f.reason()).contains("live data failed 3 polls in a row", "API timeout"));
        source.liveDown = false;
        poll.run();                                           // failed: polls nothing more
        assertThat(out.bars).hasSize(1);
    }

    @Test
    void redeliveredSessionStartedIsIgnored() {
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 10)));
        SessionConfig s = session("s1", TradingMode.HISTORICAL, "AAPL");

        publisher.onSessionStarted(s);
        publisher.onSessionStarted(s);

        assertThat(out.bars).hasSize(1);
    }

    @Test
    void livePollPublishesOnlyNewBars() {
        SessionConfig s = session("live1", TradingMode.LIVE, "AAPL", "MSFT");
        Map<String, Instant> lastSent = new HashMap<>();
        source.latest.put("AAPL", bar("AAPL", D1, 10));
        source.latest.put("MSFT", bar("MSFT", D1, 1));

        assertThat(publisher.pollOnce(s, lastSent)).isEqualTo(2);
        assertThat(publisher.pollOnce(s, lastSent)).isZero();   // nothing new

        source.latest.put("AAPL", bar("AAPL", D2, 11));          // only AAPL moved on
        assertThat(publisher.pollOnce(s, lastSent)).isEqualTo(1);

        assertThat(out.bars).extracting(m -> m.bar().ticker() + "@" + m.bar().time())
                .containsExactly("AAPL@" + D1, "MSFT@" + D1, "AAPL@" + D2);
    }
}
