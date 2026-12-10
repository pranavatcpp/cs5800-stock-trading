package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/** Leaf: {@code period}-bar momentum is higher now than it was one bar ago. */
public class MomentumImprovesCondition implements TradingCondition {

    private final int period;

    public MomentumImprovesCondition(int period) {
        if (period < 1) {
            throw new IllegalArgumentException("MOMENTUM_IMPROVES needs period >= 1");
        }
        this.period = period;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        return ctx.momentum(period) > ctx.momentum(period, 1);   // NaN -> false
    }

    @Override
    public String toString() {
        return "MomentumImproves(" + period + ")";
    }
}
