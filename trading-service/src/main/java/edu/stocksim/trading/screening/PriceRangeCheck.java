package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.engine.Indicators;

import java.util.List;

/** The latest close is within [minPrice, maxPrice]. */
public class PriceRangeCheck extends ScreenCheck {

    private final double minPrice;
    private final double maxPrice;

    public PriceRangeCheck(double minPrice, double maxPrice) {
        this.minPrice = minPrice;
        this.maxPrice = maxPrice;
    }

    @Override
    protected boolean passes(List<PriceBar> bars) {
        double close = Indicators.last(bars).close();
        return close >= minPrice && close <= maxPrice;
    }
}
