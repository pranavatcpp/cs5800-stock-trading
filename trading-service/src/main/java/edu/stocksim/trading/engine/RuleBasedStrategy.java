package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.Signal;
import edu.stocksim.trading.rules.TradingCondition;

/**
 * STRATEGY base: every strategy is a pair of Composite rule trees.
 * If we own the stock: SELL when the sell rule is true, else HOLD.
 * Otherwise: BUY when the buy rule is true, else HOLD.
 */
public abstract class RuleBasedStrategy implements TradingStrategy {

    protected final TradingCondition buyRule;
    protected final TradingCondition sellRule;

    protected RuleBasedStrategy(TradingCondition buyRule, TradingCondition sellRule) {
        if (buyRule == null || sellRule == null) {
            throw new IllegalArgumentException("a strategy needs both a buy rule and a sell rule");
        }
        this.buyRule = buyRule;
        this.sellRule = sellRule;
    }

    @Override
    public Signal decide(MarketContext ctx) {
        if (ctx.isOwned()) {
            return sellRule.evaluate(ctx) ? Signal.SELL : Signal.HOLD;
        }
        return buyRule.evaluate(ctx) ? Signal.BUY : Signal.HOLD;
    }

    public TradingCondition buyRule() {
        return buyRule;
    }

    public TradingCondition sellRule() {
        return sellRule;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{buy=" + buyRule + ", sell=" + sellRule + "}";
    }
}
