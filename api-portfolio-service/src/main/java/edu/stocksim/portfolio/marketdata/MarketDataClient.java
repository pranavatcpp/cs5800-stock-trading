package edu.stocksim.portfolio.marketdata;

import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingMode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;

/** REST client for the Market Data Service's {@code GET /capabilities/check}. */
public class MarketDataClient {

    private final RestClient http;

    /** {@code http} must already carry the Market Data base URL. */
    public MarketDataClient(RestClient http) {
        this.http = http;
    }

    public SupportCheck check(BarInterval interval, Instant from, Instant to, TradingMode mode) {
        try {
            SupportCheck check = http.get()
                    .uri(b -> {
                        b.path("/capabilities/check")
                                .queryParam("interval", interval.code())
                                .queryParam("mode", mode.name());
                        if (from != null) {
                            b.queryParam("start", from.toString());
                        }
                        if (to != null) {
                            b.queryParam("end", to.toString());
                        }
                        return b.build();
                    })
                    .retrieve()
                    .body(SupportCheck.class);
            if (check == null) {
                throw new MarketDataUnavailableException("empty capabilities response", null);
            }
            return check;
        } catch (RestClientException e) {
            throw new MarketDataUnavailableException("market data service unavailable: " + e.getMessage(), e);
        }
    }
}
