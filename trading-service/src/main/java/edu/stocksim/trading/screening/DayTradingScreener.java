package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/**
 * Day trading on intraday bars: liquid stocks in a short uptrend, scored by how much they
 * move (average bar range %) times how busy they are now (relative volume).
 */
public class DayTradingScreener extends StockScreener {

    static final int TREND = 10;
    static final int WINDOW = 20;

    private final long minAvgVolume;

    public DayTradingScreener() {
        this(1_000);
    }

    public DayTradingScreener(long minAvgVolume) {
        this.minAvgVolume = minAvgVolume;
    }

    @Override
    protected ScreenCheck buildChain() {
        ScreenCheck head = new LiquidityCheck(minAvgVolume, WINDOW);
        head.setNext(new PriceRangeCheck(1, 100_000)).setNext(new TrendCheck(TREND));
        return head;
    }

    @Override
    protected double score(List<PriceBar> bars) {
        int window = Math.min(WINDOW, bars.size());
        double avgVolume = Indicators.avgVolume(bars, window);
        double relativeVolume = avgVolume > 0 ? Indicators.last(bars).volume() / avgVolume : 0;
        return Indicators.avgRangePct(bars, window) * relativeVolume;
    }
}
