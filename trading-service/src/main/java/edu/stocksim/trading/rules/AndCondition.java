package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/** True when every child is true. An empty AND is false (it would otherwise always fire). */
public class AndCondition extends CompositeCondition {

    public static AndCondition of(TradingCondition... conditions) {
        AndCondition and = new AndCondition();
        for (TradingCondition c : conditions) {
            and.add(c);
        }
        return and;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        if (children.isEmpty()) {
            return false;
        }
        for (TradingCondition c : children) {
            if (!c.evaluate(ctx)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected String operator() {
        return "AND";
    }
}
