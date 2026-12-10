package edu.stocksim.portfolio;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole application context with its real configuration and Boot's own JSON setup,
 * on H2 instead of PostgreSQL. RabbitMQ listeners are not started (no broker needed), and
 * the Market Data URL points nowhere, so session creation that passes validation gets 503.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:app;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "market-data.base-url=http://127.0.0.1:1"
})
class ApiPortfolioApplicationTest {

    @Autowired
    TestRestTemplate http;

    static HttpEntity<String> json(String body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, h);
    }

    @Test
    void servesTheDashboard() {
        ResponseEntity<String> page = http.getForEntity("/", String.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("Stock Trading Simulator").contains("app.js");
        assertThat(http.getForEntity("/app.js", String.class).getBody()).contains("/sessions");
    }

    @Test
    void readsTheArchitectureRequestBodyAndRejectsABadIntervalWith400() {
        ResponseEntity<String> r = http.postForEntity("/sessions", json("""
                {"balance": 1000, "mode": "HISTORICAL", "intent": "DAY_TRADING", "interval": "1d",
                 "tickers": ["AAPL"], "start_date": "2024-01-02T00:00:00Z", "end_date": "2024-02-01T00:00:00Z",
                 "strategy": "momentum"}"""), String.class);
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(r.getBody()).contains("does not suit DAY_TRADING");
    }

    @Test
    void aValidSessionNeedsMarketDataAnd503sWithoutIt() {
        ResponseEntity<String> r = http.postForEntity("/sessions", json("""
                {"balance": 1000, "mode": "HISTORICAL", "intent": "LONG_TERM", "interval": "1d",
                 "tickers": ["AAPL"], "start_date": "2024-01-02T00:00:00Z", "end_date": "2024-02-01T00:00:00Z"}"""),
                String.class);
        assertThat(r.getStatusCode().value()).isEqualTo(503);
        assertThat(r.getBody()).contains("market data service unavailable");
    }

    @Test
    void unknownSessionIs404() {
        assertThat(http.getForEntity("/sessions/nope/portfolio", String.class).getStatusCode().value()).isEqualTo(404);
    }
}
