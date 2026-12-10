package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/** Average volume over the last {@code period} bars is at least {@code minAvgVolume}. */
public class LiquidityCheck extends ScreenCheck {

    private final long minAvgVolume;
    private final int period;

    public LiquidityCheck(long minAvgVolume, int period) {
        this.minAvgVolume = minAvgVolume;
        this.period = period;
    }

    @Override
    protected boolean passes(List<PriceBar> bars) {
        return Indicators.avgVolume(bars, period) >= minAvgVolume;
    }
}
