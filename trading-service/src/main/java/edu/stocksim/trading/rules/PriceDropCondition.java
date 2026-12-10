package edu.stocksim.trading.rules;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.MarketContext;

/** Leaf: the close fell at least {@code pctDrop}% versus the close {@code lookback} bars ago. */
public class PriceDropCondition implements TradingCondition {

    private final double pctDrop;
    private final int lookback;

    public PriceDropCondition(double pctDrop) {
        this(pctDrop, 1);
    }

    public PriceDropCondition(double pctDrop, int lookback) {
        if (pctDrop < 0 || lookback < 1) {
            throw new IllegalArgumentException("PRICE_DROP needs pct >= 0 and lookback >= 1");
        }
        this.pctDrop = pctDrop;
        this.lookback = lookback;
    }

    @Override
    public boolean evaluate(MarketContext ctx) {
        PriceBar past = ctx.barsAgo(lookback);
        if (past == null || past.close() == 0) {
            return false;
        }
        double changePct = (ctx.current().close() / past.close() - 1) * 100;
        return changePct <= -pctDrop;
    }

    @Override
    public String toString() {
        return "PriceDrop(" + pctDrop + "%, " + lookback + ")";
    }
}
