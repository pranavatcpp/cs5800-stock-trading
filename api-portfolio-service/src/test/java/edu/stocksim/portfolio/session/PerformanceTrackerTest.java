package edu.stocksim.portfolio.session;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class PerformanceTrackerTest {

    static final Instant D1 = Instant.parse("2024-01-02T00:00:00Z");
    static final Instant D2 = Instant.parse("2024-01-03T00:00:00Z");

    final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
    final PerformanceTracker tracker = new PerformanceTracker(portfolios);

    @BeforeEach
    void setUp() {
        portfolios.create(new SessionConfig("s1", TradingMode.HISTORICAL, TradingIntent.LONG_TERM, BarInterval.DAY_1,
                List.of("AAPL", "MSFT"), D1, D2, 10_000, "momentum", null));
        Portfolio p = portfolios.load("s1");
        p.buy("AAPL", 10, 100);
        p.buy("MSFT", 5, 200);
        p.sell("MSFT", 5, 220);   // realized +100
        portfolios.save(p);
    }

    @Test
    void valuesHoldingsAtTheLatestProcessedPrice() {
        tracker.onPriceProcessed("s1", "AAPL", D1, 110);
        PortfolioView v = tracker.report("s1");

        assertThat(v.cash()).isEqualTo(10_000 - 1_000 - 1_000 + 1_100);
        assertThat(v.holdings()).singleElement().satisfies(h -> {
            assertThat(h.ticker()).isEqualTo("AAPL");
            assertThat(h.shares()).isEqualTo(10);
            assertThat(h.avgCost()).isEqualTo(100);
            assertThat(h.latestPrice()).isEqualTo(110);
            assertThat(h.marketValue()).isEqualTo(1_100);
            assertThat(h.unrealizedPnl()).isEqualTo(100);
        });
        assertThat(v.realizedPnl()).isEqualTo(100);
        assertThat(v.unrealizedPnl()).isEqualTo(100);
        assertThat(v.equity()).isEqualTo(9_100 + 1_100);
        assertThat(v.totalReturnPct()).isCloseTo(2.0, within(1e-9));
        assertThat(v.pricesAsOf()).isEqualTo(D1);
    }

    @Test
    void valueChangesWithPricesEvenWithoutTrades() {
        tracker.onPriceProcessed("s1", "AAPL", D1, 110);
        double before = tracker.report("s1").equity();
        tracker.onPriceProcessed("s1", "AAPL", D2, 90);
        assertThat(tracker.report("s1").equity()).isEqualTo(before - 200);
    }

    @Test
    void anOlderPriceNeverReplacesANewerOne() {
        tracker.onPriceProcessed("s1", "AAPL", D2, 90);
        tracker.onPriceProcessed("s1", "AAPL", D1, 500);
        assertThat(tracker.latestPrice("s1", "AAPL")).isEqualTo(90);
    }

    @Test
    void pricesAreKeptPerSession() {
        tracker.onPriceProcessed("other", "AAPL", D1, 999);
        assertThat(tracker.latestPrice("s1", "AAPL")).isNull();
        assertThat(tracker.report("s1").holdings().get(0).latestPrice()).isEqualTo(100);   // falls back to cost
    }

    @Test
    void unknownSessionHasNoReport() {
        assertThat(tracker.report("nope")).isNull();
    }
}
