package edu.stocksim.marketdata.source;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** ADAPTER: raw Alpaca JSON becomes PriceBars, the same way for both modes. */
class AdapterConversionTest {

    private final Instant from = Instant.parse("2024-01-01T00:00:00Z");
    private final Instant to = Instant.parse("2024-01-05T00:00:00Z");

    @Test
    void historicalConvertsDailyBars() {
        FakeApiClient api = new FakeApiClient();
        api.bars = Fixtures.json("aapl-1day.json").get("bars");

        List<PriceBar> bars = new HistoricalDataAdapter(api).getBars("AAPL", BarInterval.DAY_1, from, to);

        assertThat(api.lastApiInterval).isEqualTo("1Day");
        assertThat(bars).hasSize(2);
        PriceBar first = bars.get(0);
        assertThat(first).isEqualTo(new PriceBar("AAPL", Instant.parse("2024-01-02T05:00:00Z"),
                BarInterval.DAY_1, 187.15, 188.44, 183.885, 185.64, 82_488_674L));
    }

    @Test
    void liveConvertsIntradayBarsTheSameWay() {
        FakeApiClient api = new FakeApiClient();
        api.bars = Fixtures.json("aapl-5min-page1.json").get("bars");

        List<PriceBar> bars = new LiveDataAdapter(api).getBars("AAPL", BarInterval.MIN_5, from, to);

        assertThat(api.lastApiInterval).isEqualTo("5Min");
        assertThat(bars).extracting(PriceBar::time).containsExactly(
                Instant.parse("2024-01-02T14:30:00Z"), Instant.parse("2024-01-02T14:35:00Z"));
        assertThat(bars).allSatisfy(b -> assertThat(b.interval()).isEqualTo(BarInterval.MIN_5));
        assertThat(bars.get(1).close()).isEqualTo(186.75);
        assertThat(bars.get(1).volume()).isEqualTo(98_012L);
    }

    @Test
    void mapsEveryIntervalToAlpacaTimeframe() {
        assertThat(AlpacaFormat.toApiInterval(BarInterval.MIN_1)).isEqualTo("1Min");
        assertThat(AlpacaFormat.toApiInterval(BarInterval.MIN_15)).isEqualTo("15Min");
        assertThat(AlpacaFormat.toApiInterval(BarInterval.HOUR_1)).isEqualTo("1Hour");
    }

    @Test
    void latestBarIsConvertedOrNullWhenMissing() {
        FakeApiClient api = new FakeApiClient();
        LiveDataAdapter live = new LiveDataAdapter(api);
        assertThat(live.getLatest("AAPL", BarInterval.MIN_5)).isNull();

        api.latest = Fixtures.json("aapl-latest-5min.json").get("bars").get(0);
        PriceBar latest = live.getLatest("AAPL", BarInterval.MIN_5);
        assertThat(latest.time()).isEqualTo(Instant.parse("2024-01-02T14:40:00Z"));
        assertThat(latest.close()).isEqualTo(186.3);
    }
}
