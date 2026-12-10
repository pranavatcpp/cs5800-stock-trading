package edu.stocksim.marketdata.source;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FixtureStockApiClientTest {

    private final HistoricalDataAdapter adapter = new HistoricalDataAdapter(new FixtureStockApiClient());

    @Test
    void servesFixtureBarsThroughTheRealAdapter() {
        List<PriceBar> bars = adapter.getBars("AAA", BarInterval.DAY_1,
                Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2024-01-31T23:59:59Z"));
        assertThat(bars).hasSize(22);
        assertThat(bars).extracting(PriceBar::time).isSorted();
        assertThat(bars.get(0).ticker()).isEqualTo("AAA");
        assertThat(bars.get(0).volume()).isPositive();
    }

    @Test
    void hasIntradayBarsForDayTrading() {
        List<PriceBar> bars = adapter.getBars("BBB", BarInterval.MIN_5,
                Instant.parse("2024-03-04T00:00:00Z"), Instant.parse("2024-03-04T23:59:59Z"));
        assertThat(bars).hasSize(78);
        assertThat(bars.get(1).time()).isEqualTo(Instant.parse("2024-03-04T14:35:00Z"));
    }

    @Test
    void unknownSymbolsHaveNoData() {
        assertThat(adapter.getBars("ZZZ", BarInterval.DAY_1, Instant.EPOCH, Instant.now())).isEmpty();
        assertThat(adapter.getLatest("ZZZ", BarInterval.DAY_1)).isNull();
    }
}
