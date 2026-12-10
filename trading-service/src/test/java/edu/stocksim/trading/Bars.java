package edu.stocksim.trading;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.MarketContext;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Test bars: one per day from 2024-01-01, high/low = close ± rangePct/2. */
public final class Bars {

    public static final Instant T0 = Instant.parse("2024-01-01T00:00:00Z");

    private Bars() {
    }

    public static PriceBar bar(String ticker, int day, double close, long volume) {
        return bar(ticker, day, close, volume, 0.02);
    }

    public static PriceBar bar(String ticker, int day, double close, long volume, double rangePct) {
        double half = close * rangePct / 2;
        return new PriceBar(ticker, T0.plus(Duration.ofDays(day)), BarInterval.DAY_1,
                close, close + half, close - half, close, volume);
    }

    public static List<PriceBar> closes(String ticker, double... closes) {
        long[] volumes = new long[closes.length];
        java.util.Arrays.fill(volumes, 1_000_000);
        return of(ticker, closes, volumes);
    }

    public static List<PriceBar> of(String ticker, double[] closes, long[] volumes) {
        List<PriceBar> bars = new ArrayList<>();
        for (int i = 0; i < closes.length; i++) {
            bars.add(bar(ticker, i, closes[i], volumes[i]));
        }
        return bars;
    }

    /** {@code n} closes rising linearly from {@code start} by {@code step} per bar. */
    public static List<PriceBar> trend(String ticker, int n, double start, double step, long volume) {
        return trend(ticker, n, start, step, volume, 0.02);
    }

    public static List<PriceBar> trend(String ticker, int n, double start, double step, long volume, double rangePct) {
        List<PriceBar> bars = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            bars.add(bar(ticker, i, start + step * i, volume, rangePct));
        }
        return bars;
    }

    public static MarketContext ctx(List<PriceBar> bars) {
        return new MarketContext(bars.get(0).ticker(), bars, 0);
    }

    public static MarketContext owned(List<PriceBar> bars, int qty) {
        return new MarketContext(bars.get(0).ticker(), bars, qty);
    }
}
