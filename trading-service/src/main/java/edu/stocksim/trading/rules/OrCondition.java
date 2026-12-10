package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/** True when at least one child is true. */
public class OrCondition extends CompositeCondition {

    public static OrCondition of(TradingCondition... conditions) {
        OrCondition or = new OrCondition();
        for (TradingCondition c : conditions) {
            or.add(c);
        }
        return or;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        for (TradingCondition c : children) {
            if (c.evaluate(ctx)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected String operator() {
        return "OR";
    }
}
