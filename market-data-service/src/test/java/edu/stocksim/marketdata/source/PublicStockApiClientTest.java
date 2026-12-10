package edu.stocksim.marketdata.source;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.hamcrest.Matchers.startsWith;

class PublicStockApiClientTest {

    private MockRestServiceServer server;
    private PublicStockApiClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://data.example")
                .defaultHeader("APCA-API-KEY-ID", "key");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new PublicStockApiClient(builder.build(), "iex");
    }

    @Test
    void followsNextPageTokenAndMergesPages() {
        server.expect(requestTo(startsWith("https://data.example/v2/stocks/AAPL/bars")))
                .andExpect(queryParam("timeframe", "5Min"))
                .andExpect(queryParam("feed", "iex"))
                .andExpect(queryParam("sort", "asc"))
                .andExpect(header("APCA-API-KEY-ID", "key"))
                .andRespond(withSuccess(Fixtures.text("aapl-5min-page1.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(startsWith("https://data.example/v2/stocks/AAPL/bars")))
                .andExpect(queryParam("page_token", "QUFQTHxNfDIwMjQtMDEtMDJUMTQ6MzU6MDBa"))
                .andRespond(withSuccess(Fixtures.text("aapl-5min-page2.json"), MediaType.APPLICATION_JSON));

        JsonNode bars = client.fetchBars("AAPL", "5Min",
                Instant.parse("2024-01-02T14:30:00Z"), Instant.parse("2024-01-02T15:00:00Z"));

        assertThat(bars).hasSize(3);
        assertThat(bars.get(2).get("t").asText()).isEqualTo("2024-01-02T14:40:00Z");
        server.verify();
    }

    @Test
    void latestAsksForNewestBarOnly() {
        server.expect(requestTo(startsWith("https://data.example/v2/stocks/AAPL/bars")))
                .andExpect(queryParam("sort", "desc"))
                .andExpect(queryParam("limit", "1"))
                .andRespond(withSuccess(Fixtures.text("aapl-latest-5min.json"), MediaType.APPLICATION_JSON));

        JsonNode latest = client.fetchLatest("AAPL", "5Min");

        assertThat(latest.get("c").asDouble()).isEqualTo(186.3);
        server.verify();
    }

    @Test
    void latestIsMissingWhenApiHasNoBars() {
        server.expect(requestTo(startsWith("https://data.example/v2/stocks/AAPL/bars")))
                .andRespond(withSuccess("{\"bars\":null,\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        assertThat(client.fetchLatest("AAPL", "1Day").isMissingNode()).isTrue();
    }
}
