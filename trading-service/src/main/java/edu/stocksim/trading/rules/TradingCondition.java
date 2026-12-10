package edu.stocksim.trading.rules;

import edu.stocksim.trading.engine.MarketContext;

/**
 * COMPOSITE component: a single condition and a group of conditions are evaluated the same
 * way, so rules like AND(PriceDrop, OR(VolumeIncrease, MomentumImproves)) nest freely.
 */
public interface TradingCondition {
    boolean evaluate(MarketContext ctx);
}
