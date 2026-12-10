package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/** Leaf (UML addition): {@code period}-bar momentum is above {@code threshold} (default 0). */
public class MomentumAboveCondition implements TradingCondition {

    private final int period;
    private final double threshold;

    public MomentumAboveCondition(int period, double threshold) {
        if (period < 1) {
            throw new IllegalArgumentException("MOMENTUM_ABOVE needs period >= 1");
        }
        this.period = period;
        this.threshold = threshold;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        return ctx.momentum(period) > threshold;   // NaN -> false
    }

    @Override
    public String toString() {
        return "MomentumAbove(" + period + ", " + threshold + ")";
    }
}
