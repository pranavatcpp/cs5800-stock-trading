package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SupportCheck;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * ADAPTER for historical simulation: turns Alpaca's raw bar JSON into PriceBars and
 * knows how far back the API's history goes for each interval.
 */
public class HistoricalDataAdapter implements MarketDataSource {

    /** Alpaca's free plan has every interval back to 2016; ~9 years is a safe bound. */
    public static final Duration DEFAULT_LOOKBACK = Duration.ofDays(9 * 365);

    /** Guard against a range that would replay millions of bars. */
    static final long MAX_BARS_PER_TICKER = 100_000;

    private final PublicStockApiClient apiClient;
    private final Map<BarInterval, Duration> maxLookback;
    private final Clock clock;

    public HistoricalDataAdapter(PublicStockApiClient apiClient) {
        this(apiClient, defaultLookback(), Clock.systemUTC());
    }

    public HistoricalDataAdapter(PublicStockApiClient apiClient,
                                 Map<BarInterval, Duration> maxLookback, Clock clock) {
        this.apiClient = apiClient;
        this.maxLookback = new EnumMap<>(maxLookback);
        this.clock = clock;
    }

    @Override
    public List<PriceBar> getBars(String ticker, BarInterval interval, Instant from, Instant to) {
        JsonNode raw = apiClient.fetchBars(ticker, toApiInterval(interval), from, to);
        return AlpacaFormat.toPriceBars(ticker, interval, raw);
    }

    @Override
    public PriceBar getLatest(String ticker, BarInterval interval) {
        JsonNode raw = apiClient.fetchLatest(ticker, toApiInterval(interval));
        return raw.isMissingNode() ? null : toPriceBar(ticker, interval, raw);
    }

    @Override
    public SupportCheck supports(BarInterval interval, Instant from, Instant to) {
        Instant now = clock.instant();
        if (interval == null) {
            return SupportCheck.no("interval is required");
        }
        if (from == null || to == null) {
            return SupportCheck.no("historical mode needs a start and an end date");
        }
        if (!from.isBefore(to)) {
            return SupportCheck.no("start must be before end");
        }
        if (to.isAfter(now)) {
            return SupportCheck.no("historical range cannot end in the future");
        }
        Duration lookback = maxLookback.get(interval);
        if (lookback == null) {
            return SupportCheck.no("the API does not provide " + interval.code() + " bars");
        }
        if (from.isBefore(now.minus(lookback))) {
            return SupportCheck.no("the API has " + interval.code() + " history only back to "
                    + now.minus(lookback).toString().substring(0, 10));
        }
        long bars = Duration.between(from, to).dividedBy(interval.duration());
        if (bars > MAX_BARS_PER_TICKER) {
            return SupportCheck.no("range is too long for " + interval.code()
                    + " bars (max " + MAX_BARS_PER_TICKER + " per ticker)");
        }
        return SupportCheck.ok();
    }

    private String toApiInterval(BarInterval i) {
        return AlpacaFormat.toApiInterval(i);
    }

    private PriceBar toPriceBar(String ticker, BarInterval interval, JsonNode raw) {
        return AlpacaFormat.toPriceBar(ticker, interval, raw);
    }

    private static Map<BarInterval, Duration> defaultLookback() {
        Map<BarInterval, Duration> m = new EnumMap<>(BarInterval.class);
        for (BarInterval i : BarInterval.values()) {
            m.put(i, DEFAULT_LOOKBACK);
        }
        return m;
    }
}
