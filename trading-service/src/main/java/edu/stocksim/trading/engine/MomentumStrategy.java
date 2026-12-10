package edu.stocksim.trading.engine;

import edu.stocksim.trading.rules.AndCondition;
import edu.stocksim.trading.rules.MomentumAboveCondition;
import edu.stocksim.trading.rules.MomentumBelowCondition;
import edu.stocksim.trading.rules.MomentumImprovesCondition;

/**
 * Buy when {@code lookback}-bar momentum is positive AND improving;
 * sell when it turns negative.
 */
public class MomentumStrategy extends RuleBasedStrategy {

    private final int lookback;

    public MomentumStrategy(int lookback) {
        super(AndCondition.of(new MomentumAboveCondition(lookback, 0), new MomentumImprovesCondition(lookback)),
              new MomentumBelowCondition(lookback, 0));
        this.lookback = lookback;
    }

    public int lookback() {
        return lookback;
    }
}
