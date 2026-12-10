package edu.stocksim.marketdata.source;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SupportCheck;

import java.time.Instant;
import java.util.List;

/**
 * ADAPTER target: the one interface the rest of the system uses for market data.
 * Nothing downstream knows whether the data is historical or live.
 */
public interface MarketDataSource {

    /** Bars for [from, to] in time order. */
    List<PriceBar> getBars(String ticker, BarInterval interval, Instant from, Instant to);

    /** The latest completed bar, or {@code null} if the API has none. */
    PriceBar getLatest(String ticker, BarInterval interval);

    /** Whether the API can provide this interval for this range. */
    SupportCheck supports(BarInterval interval, Instant from, Instant to);
}
