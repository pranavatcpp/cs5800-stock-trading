package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/**
 * Leaf (UML addition): the short SMA crossed the long SMA on this bar, upwards
 * ({@code above}) or downwards. "Crossed" = on the other side one bar ago.
 */
public class SmaCrossCondition implements TradingCondition {

    private final int shortPeriod;
    private final int longPeriod;
    private final boolean above;

    public SmaCrossCondition(int shortPeriod, int longPeriod, boolean above) {
        if (shortPeriod < 1 || longPeriod <= shortPeriod) {
            throw new IllegalArgumentException("SMA cross needs 1 <= short < long");
        }
        this.shortPeriod = shortPeriod;
        this.longPeriod = longPeriod;
        this.above = above;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        double s = ctx.sma(shortPeriod), l = ctx.sma(longPeriod);
        double sPrev = ctx.sma(shortPeriod, 1), lPrev = ctx.sma(longPeriod, 1);
        return above
                ? s > l && sPrev <= lPrev       // NaN -> false
                : s < l && sPrev >= lPrev;
    }

    @Override
    public String toString() {
        return "SmaCross" + (above ? "Above" : "Below") + "(" + shortPeriod + ", " + longPeriod + ")";
    }
}
