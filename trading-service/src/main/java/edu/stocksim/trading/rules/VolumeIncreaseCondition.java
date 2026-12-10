package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/**
 * Leaf: the current bar's volume is at least {@code pctIncrease}% above the average volume of
 * the {@code period} bars before it (the "trading value increases" condition).
 */
public class VolumeIncreaseCondition implements TradingCondition {

    private final double pctIncrease;
    private final int period;

    public VolumeIncreaseCondition(double pctIncrease) {
        this(pctIncrease, 5);
    }

    public VolumeIncreaseCondition(double pctIncrease, int period) {
        if (pctIncrease < 0 || period < 1) {
            throw new IllegalArgumentException("VOLUME_INCREASE needs pct >= 0 and period >= 1");
        }
        this.pctIncrease = pctIncrease;
        this.period = period;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        double avg = ctx.avgVolumeBefore(period);
        return avg > 0 && ctx.current().volume() >= avg * (1 + pctIncrease / 100);
    }

    @Override
    public String toString() {
        return "VolumeIncrease(" + pctIncrease + "%, " + period + ")";
    }
}
