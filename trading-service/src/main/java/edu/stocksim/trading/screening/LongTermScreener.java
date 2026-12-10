package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/**
 * Long-term investing on daily bars: liquid, sensibly priced stocks in a 50-day uptrend,
 * scored by how far the close is above its 50-day average (trend strength).
 */
public class LongTermScreener extends StockScreener {

    static final int TREND = 50;

    private final long minAvgVolume;

    public LongTermScreener() {
        this(100_000);
    }

    public LongTermScreener(long minAvgVolume) {
        this.minAvgVolume = minAvgVolume;
    }

    @Override
    protected ScreenCheck buildChain() {
        ScreenCheck head = new LiquidityCheck(minAvgVolume, 20);
        head.setNext(new PriceRangeCheck(5, 100_000)).setNext(new TrendCheck(TREND));
        return head;
    }

    @Override
    protected double score(List<PriceBar> bars) {
        return Indicators.last(bars).close() / Indicators.sma(bars, TREND, 0) - 1;
    }
}
