package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Alpaca's interval names and bar JSON, shared by both adapters. */
final class AlpacaFormat {

    private AlpacaFormat() {
    }

    static String toApiInterval(BarInterval i) {
        return switch (i) {
            case MIN_1 -> "1Min";
            case MIN_5 -> "5Min";
            case MIN_15 -> "15Min";
            case HOUR_1 -> "1Hour";
            case DAY_1 -> "1Day";
        };
    }

    /** One Alpaca bar {@code {"t","o","h","l","c","v"}} as a PriceBar. */
    static PriceBar toPriceBar(String ticker, BarInterval interval, JsonNode raw) {
        return new PriceBar(
                ticker,
                Instant.parse(raw.get("t").asText()),
                interval,
                raw.get("o").asDouble(),
                raw.get("h").asDouble(),
                raw.get("l").asDouble(),
                raw.get("c").asDouble(),
                raw.get("v").asLong());
    }

    static List<PriceBar> toPriceBars(String ticker, BarInterval interval, JsonNode rawArray) {
        List<PriceBar> bars = new ArrayList<>();
        if (rawArray != null && rawArray.isArray()) {
            rawArray.forEach(raw -> bars.add(toPriceBar(ticker, interval, raw)));
        }
        return bars;
    }
}
