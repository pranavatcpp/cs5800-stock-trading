package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/** Uptrend: the latest close is above its {@code lookback}-bar SMA (needs that many bars). */
public class TrendCheck extends ScreenCheck {

    private final int lookback;

    public TrendCheck(int lookback) {
        this.lookback = lookback;
    }

    @Override
    protected boolean passes(List<PriceBar> bars) {
        return Indicators.last(bars).close() > Indicators.sma(bars, lookback, 0);   // NaN -> false
    }
}
