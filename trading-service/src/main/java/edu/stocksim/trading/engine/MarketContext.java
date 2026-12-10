package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;

import java.util.List;

/**
 * What a rule may look at when deciding on one stock at one bar: that stock's bars up to
 * and including the current one, and how many shares we hold. Nothing later exists here.
 */
public class MarketContext {

    private final String ticker;
    private final List<PriceBar> bars;
    private final int positionQty;

    public MarketContext(String ticker, List<PriceBar> bars, int positionQty) {
        if (bars.isEmpty()) {
            throw new IllegalArgumentException("MarketContext needs at least the current bar");
        }
        this.ticker = ticker;
        this.bars = List.copyOf(bars);
        this.positionQty = positionQty;
    }

    public String ticker() {
        return ticker;
    }

    public List<PriceBar> bars() {
        return bars;
    }

    public int positionQty() {
        return positionQty;
    }

    public boolean isOwned() {
        return positionQty > 0;
    }

    public PriceBar current() {
        return Indicators.last(bars);
    }

    /** The bar {@code barsAgo} before the current one, or null if there is none. */
    public PriceBar barsAgo(int barsAgo) {
        int i = bars.size() - 1 - barsAgo;
        return i < 0 ? null : bars.get(i);
    }

    public double sma(int period) {
        return Indicators.sma(bars, period, 0);
    }

    public double sma(int period, int barsAgo) {
        return Indicators.sma(bars, period, barsAgo);
    }

    public double momentum(int period) {
        return Indicators.momentum(bars, period, 0);
    }

    public double momentum(int period, int barsAgo) {
        return Indicators.momentum(bars, period, barsAgo);
    }

    public double avgVolumeBefore(int period) {
        return Indicators.avgVolumeBefore(bars, period);
    }
}
