package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * ADAPTEE: the open public stock API, Alpaca Market Data v2. Speaks raw JSON
 * ({@code {"bars":[{"t","o","h","l","c","v"}...],"next_page_token":...}}) and Alpaca's
 * own interval names ({@code 1Min}, {@code 1Day}, ...). Knows nothing of PriceBar.
 */
public class PublicStockApiClient {

    /** Alpaca's maximum page size for bars. */
    static final int PAGE_LIMIT = 10_000;

    private final RestClient http;
    private final String feed;

    /** {@code http} must already carry the base URL and the APCA-API-* key headers. */
    public PublicStockApiClient(RestClient http, String feed) {
        this.http = http;
        this.feed = feed;
    }

    /** All bars in [from, to], following {@code next_page_token}. Returns one JSON array. */
    public JsonNode fetchBars(String symbol, String apiInterval, Instant from, Instant to) {
        ArrayNode all = JsonNodeFactory.instance.arrayNode();
        String pageToken = null;
        do {
            String token = pageToken;
            JsonNode page = http.get()
                    .uri(b -> barsUri(b, symbol, apiInterval, from, to, token, "asc", PAGE_LIMIT))
                    .retrieve()
                    .body(JsonNode.class);
            addBars(all, page);
            pageToken = text(page, "next_page_token");
        } while (pageToken != null);
        return all;
    }

    /**
     * The most recent completed bar of this interval, or a missing node if there is none.
     * Uses the bars endpoint (newest first, limit 1) so every interval works, not only 1Min.
     */
    public JsonNode fetchLatest(String symbol, String apiInterval) {
        Instant to = Instant.now();
        Instant from = to.minus(apiInterval.endsWith("Day") ? 10 : 5, ChronoUnit.DAYS);
        JsonNode page = http.get()
                .uri(b -> barsUri(b, symbol, apiInterval, from, to, null, "desc", 1))
                .retrieve()
                .body(JsonNode.class);
        JsonNode bars = page == null ? null : page.get("bars");
        return bars != null && bars.isArray() && !bars.isEmpty()
                ? bars.get(0)
                : JsonNodeFactory.instance.missingNode();
    }

    private URI barsUri(UriBuilder b, String symbol, String timeframe, Instant from, Instant to,
                        String pageToken, String sort, int limit) {
        b.path("/v2/stocks/{symbol}/bars")
                .queryParam("timeframe", timeframe)
                .queryParam("start", from.toString())
                .queryParam("end", to.toString())
                .queryParam("limit", limit)
                .queryParam("adjustment", "split")
                .queryParam("feed", feed)
                .queryParam("sort", sort);
        if (pageToken != null) {
            b.queryParam("page_token", pageToken);
        }
        return b.build(symbol);
    }

    private static void addBars(ArrayNode all, JsonNode page) {
        JsonNode bars = page == null ? null : page.get("bars");
        if (bars != null && bars.isArray()) {
            bars.forEach(all::add);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || v.isNull() || v.asText().isEmpty() ? null : v.asText();
    }
}
