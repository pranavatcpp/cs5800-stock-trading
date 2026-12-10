package edu.stocksim.trading.engine;

import edu.stocksim.trading.rules.SmaCrossCondition;

/** Buy when the short SMA crosses above the long SMA; sell when it crosses back below. */
public class MovingAverageCrossoverStrategy extends RuleBasedStrategy {

    private final int shortPeriod;
    private final int longPeriod;

    public MovingAverageCrossoverStrategy(int shortPeriod, int longPeriod) {
        super(new SmaCrossCondition(shortPeriod, longPeriod, true),
              new SmaCrossCondition(shortPeriod, longPeriod, false));
        this.shortPeriod = shortPeriod;
        this.longPeriod = longPeriod;
    }

    public int shortPeriod() {
        return shortPeriod;
    }

    public int longPeriod() {
        return longPeriod;
    }
}
