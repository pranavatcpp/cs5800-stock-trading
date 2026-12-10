package edu.stocksim.trading.engine;

import edu.stocksim.trading.rules.TradingCondition;

/** The user's own buy and sell rule trees, from the {@code rules} field of POST /sessions. */
public class CustomRuleStrategy extends RuleBasedStrategy {

    public CustomRuleStrategy(TradingCondition buy, TradingCondition sell) {
        super(buy, sell);
    }
}
