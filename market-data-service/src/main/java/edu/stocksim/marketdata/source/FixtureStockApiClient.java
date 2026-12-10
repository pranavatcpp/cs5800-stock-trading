package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import edu.stocksim.shared.messaging.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A stand-in Adaptee that serves fixed bars in Alpaca's own JSON format from
 * {@code classpath:fixtures/{SYMBOL}-{timeframe}.json} (made by scripts/generate_fixtures.py).
 * Used with {@code market-data.source=fixture} for demos without API keys, and by the
 * acceptance tests. The adapters cannot tell it from the real API.
 */
public class FixtureStockApiClient extends PublicStockApiClient {

    private final Map<String, JsonNode> cache = new ConcurrentHashMap<>();

    public FixtureStockApiClient() {
        super(null, "fixture");
    }

    @Override
    public JsonNode fetchBars(String symbol, String apiInterval, Instant from, Instant to) {
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        for (JsonNode bar : bars(symbol, apiInterval)) {
            Instant t = Instant.parse(bar.get("t").asText());
            if (!t.isBefore(from) && !t.isAfter(to)) {
                out.add(bar);
            }
        }
        return out;
    }

    @Override
    public JsonNode fetchLatest(String symbol, String apiInterval) {
        JsonNode bars = bars(symbol, apiInterval);
        return bars.isEmpty() ? JsonNodeFactory.instance.missingNode() : bars.get(bars.size() - 1);
    }

    private JsonNode bars(String symbol, String apiInterval) {
        return cache.computeIfAbsent(symbol + "-" + apiInterval, key -> {
            try (InputStream in = getClass().getResourceAsStream("/fixtures/" + key + ".json")) {
                if (in == null) {
                    return JsonNodeFactory.instance.arrayNode();   // unknown symbol: no data, like the API
                }
                return Json.mapper().readTree(in).get("bars");
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read fixture " + key, e);
            }
        });
    }
}
