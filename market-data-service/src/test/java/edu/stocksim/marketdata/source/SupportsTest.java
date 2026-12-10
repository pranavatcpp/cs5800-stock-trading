package edu.stocksim.marketdata.source;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SupportCheck;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** supports(): each adapter knows which intervals and ranges its API can provide. */
class SupportsTest {

    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private HistoricalDataAdapter historical() {
        return new HistoricalDataAdapter(new FakeApiClient(), Map.of(
                BarInterval.MIN_1, Duration.ofDays(30),
                BarInterval.DAY_1, Duration.ofDays(3650)), clock);
    }

    @Test
    void acceptsARangeInsideTheApiHistory() {
        SupportCheck c = historical().supports(BarInterval.DAY_1,
                Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2024-12-31T00:00:00Z"));
        assertThat(c.supported()).isTrue();
    }

    @Test
    void rejectsIntervalOlderThanTheApiProvides() {
        SupportCheck c = historical().supports(BarInterval.MIN_1,
                NOW.minus(Duration.ofDays(60)), NOW.minus(Duration.ofDays(50)));
        assertThat(c.supported()).isFalse();
        assertThat(c.reason()).contains("1m history only back to 2026-05-02");
    }

    @Test
    void rejectsIntervalTheApiDoesNotOffer() {
        SupportCheck c = historical().supports(BarInterval.MIN_5,
                NOW.minus(Duration.ofDays(2)), NOW.minus(Duration.ofDays(1)));
        assertThat(c.supported()).isFalse();
        assertThat(c.reason()).contains("does not provide 5m");
    }

    @Test
    void rejectsMissingReversedOrFutureRanges() {
        HistoricalDataAdapter h = historical();
        assertThat(h.supports(BarInterval.DAY_1, null, NOW).supported()).isFalse();
        assertThat(h.supports(BarInterval.DAY_1, NOW, NOW.minus(Duration.ofDays(1))).supported()).isFalse();
        assertThat(h.supports(BarInterval.DAY_1, NOW.minus(Duration.ofDays(5)), NOW.plus(Duration.ofDays(1)))
                .reason()).contains("future");
    }

    @Test
    void rejectsRangesWithTooManyBars() {
        HistoricalDataAdapter h = new HistoricalDataAdapter(new FakeApiClient(),
                Map.of(BarInterval.MIN_1, Duration.ofDays(3650)), clock);
        SupportCheck c = h.supports(BarInterval.MIN_1, NOW.minus(Duration.ofDays(365)), NOW);
        assertThat(c.supported()).isFalse();
        assertThat(c.reason()).contains("too long");
    }

    @Test
    void liveSupportsEveryIntervalWithoutDates() {
        LiveDataAdapter live = new LiveDataAdapter(new FakeApiClient());
        for (BarInterval i : BarInterval.values()) {
            assertThat(live.supports(i, null, null).supported()).isTrue();
        }
        assertThat(live.supports(BarInterval.MIN_1, null, Instant.parse("2020-01-01T00:00:00Z"))
                .supported()).isFalse();
    }
}
