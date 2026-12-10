package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;

/** Adaptee stand-in: returns canned Alpaca JSON and records the interval it was asked for. */
class FakeApiClient extends PublicStockApiClient {

    JsonNode bars = JsonNodeFactory.instance.arrayNode();
    JsonNode latest = JsonNodeFactory.instance.missingNode();
    String lastApiInterval;

    FakeApiClient() {
        super(null, "iex");
    }

    @Override
    public JsonNode fetchBars(String symbol, String apiInterval, Instant from, Instant to) {
        lastApiInterval = apiInterval;
        return bars;
    }

    @Override
    public JsonNode fetchLatest(String symbol, String apiInterval) {
        lastApiInterval = apiInterval;
        return latest;
    }
}
