package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;

import java.util.List;

/**
 * Price indicators over a list of bars that have ALREADY been received (oldest first).
 * {@code barsAgo} = 0 means "as of the latest bar". If there are not enough bars, the result
 * is {@code NaN}; every comparison with NaN is false, so rules simply do not fire.
 */
public final class Indicators {

    private Indicators() {
    }

    /** Simple moving average of the closes of the {@code period} bars ending {@code barsAgo} back. */
    public static double sma(List<PriceBar> bars, int period, int barsAgo) {
        int end = bars.size() - barsAgo;              // exclusive
        int start = end - period;
        if (period <= 0 || start < 0) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = start; i < end; i++) {
            sum += bars.get(i).close();
        }
        return sum / period;
    }

    /** Rate of change: close / close {@code period} bars earlier - 1, as of {@code barsAgo}. */
    public static double momentum(List<PriceBar> bars, int period, int barsAgo) {
        int now = bars.size() - 1 - barsAgo;
        int then = now - period;
        if (period <= 0 || then < 0) {
            return Double.NaN;
        }
        double past = bars.get(then).close();
        return past == 0 ? Double.NaN : bars.get(now).close() / past - 1;
    }

    /** Average volume of the last {@code period} bars before the latest one (excludes the latest). */
    public static double avgVolumeBefore(List<PriceBar> bars, int period) {
        int end = bars.size() - 1;
        int start = end - period;
        if (period <= 0 || start < 0) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = start; i < end; i++) {
            sum += bars.get(i).volume();
        }
        return sum / period;
    }

    /** Average volume of the last {@code period} bars (or all, if fewer). NaN if empty. */
    public static double avgVolume(List<PriceBar> bars, int period) {
        if (bars.isEmpty() || period <= 0) {
            return Double.NaN;
        }
        int start = Math.max(0, bars.size() - period);
        double sum = 0;
        for (int i = start; i < bars.size(); i++) {
            sum += bars.get(i).volume();
        }
        return sum / (bars.size() - start);
    }

    /** Average (high - low) / close of the last {@code period} bars. NaN if too few. */
    public static double avgRangePct(List<PriceBar> bars, int period) {
        if (period <= 0 || bars.size() < period) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = bars.size() - period; i < bars.size(); i++) {
            PriceBar b = bars.get(i);
            sum += b.close() == 0 ? 0 : (b.high() - b.low()) / b.close();
        }
        return sum / period;
    }

    public static PriceBar last(List<PriceBar> bars) {
        return bars.isEmpty() ? null : bars.get(bars.size() - 1);
    }
}
