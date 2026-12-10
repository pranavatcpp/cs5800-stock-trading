package edu.stocksim.marketdata.publish;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.BarMessage;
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

    /** Per-ticker canned bars; a ticker named FAIL throws. */
    static final class FakeSource implements MarketDataSource {
        final Map<String, List<PriceBar>> bars = new HashMap<>();
        final Map<String, PriceBar> latest = new HashMap<>();

        @Override
        public List<PriceBar> getBars(String ticker, BarInterval i, Instant f, Instant t) {
            if (ticker.equals("FAIL")) {
                throw new IllegalStateException("API down");
            }
            return bars.getOrDefault(ticker, List.of());
        }

        @Override
        public PriceBar getLatest(String ticker, BarInterval i) {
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

        @Override
        public void publish(String routingKey, Object message) {
            keys.add(routingKey);
            bars.add((BarMessage) message);
        }
    }

    private final FakeSource source = new FakeSource();
    private final Recorder out = new Recorder();
    private final MarketDataPublisher publisher = new MarketDataPublisher(
            Map.of(TradingMode.HISTORICAL, source, TradingMode.LIVE, source), out,
            Runnable::run, null, Clock.systemUTC());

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
    void aFailingTickerIsSkippedAndTheRestStillReplay() {
        source.bars.put("AAPL", List.of(bar("AAPL", D1, 10)));

        publisher.onSessionStarted(session("s1", TradingMode.HISTORICAL, "FAIL", "AAPL"));

        assertThat(out.bars).extracting(m -> m.bar().ticker()).containsExactly("AAPL");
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
