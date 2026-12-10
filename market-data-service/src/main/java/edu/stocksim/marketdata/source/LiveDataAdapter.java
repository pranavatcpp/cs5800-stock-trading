package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SupportCheck;

import java.time.Instant;
import java.util.List;

/**
 * ADAPTER for live paper trading: the same PriceBar output as the historical adapter,
 * so the Trading Service cannot tell the modes apart.
 */
public class LiveDataAdapter implements MarketDataSource {

    private final PublicStockApiClient apiClient;

    public LiveDataAdapter(PublicStockApiClient apiClient) {
        this.apiClient = apiClient;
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

    /** Alpaca streams every interval in real time on the IEX feed; dates are not used. */
    @Override
    public SupportCheck supports(BarInterval interval, Instant from, Instant to) {
        if (interval == null) {
            return SupportCheck.no("interval is required");
        }
        if (from != null && to != null && !from.isBefore(to)) {
            return SupportCheck.no("start must be before end");
        }
        if (to != null && to.isBefore(Instant.now())) {
            return SupportCheck.no("live session end date is already in the past");
        }
        return SupportCheck.ok();
    }

    private String toApiInterval(BarInterval i) {
        return AlpacaFormat.toApiInterval(i);
    }

    private PriceBar toPriceBar(String ticker, BarInterval interval, JsonNode raw) {
        return AlpacaFormat.toPriceBar(ticker, interval, raw);
    }
}
