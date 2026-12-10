package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/**
 * Short-term trading on hourly or daily bars: liquid stocks in a 20-bar uptrend,
 * scored by 10-bar momentum.
 */
public class ShortTermScreener extends StockScreener {

    static final int TREND = 20;
    static final int MOMENTUM = 10;

    private final long minAvgVolume;

    public ShortTermScreener() {
        this(20_000);
    }

    public ShortTermScreener(long minAvgVolume) {
        this.minAvgVolume = minAvgVolume;
    }

    @Override
    protected ScreenCheck buildChain() {
        ScreenCheck head = new LiquidityCheck(minAvgVolume, 10);
        head.setNext(new PriceRangeCheck(5, 100_000)).setNext(new TrendCheck(TREND));
        return head;
    }

    @Override
    protected double score(List<PriceBar> bars) {
        return Indicators.momentum(bars, MOMENTUM, 0);
    }
}
