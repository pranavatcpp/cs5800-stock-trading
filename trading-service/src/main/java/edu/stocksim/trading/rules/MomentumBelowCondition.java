package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/** Leaf (UML addition): {@code period}-bar momentum is below {@code threshold} (default 0). */
public class MomentumBelowCondition implements TradingCondition {

    private final int period;
    private final double threshold;

    public MomentumBelowCondition(int period) {
        this(period, 0);
    }

    public MomentumBelowCondition(int period, double threshold) {
        if (period < 1) {
            throw new IllegalArgumentException("MOMENTUM_BELOW needs period >= 1");
        }
        this.period = period;
        this.threshold = threshold;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        return ctx.momentum(period) < threshold;   // NaN -> false
    }

    @Override
    public String toString() {
        return "MomentumBelow(" + period + ", " + threshold + ")";
    }
}
