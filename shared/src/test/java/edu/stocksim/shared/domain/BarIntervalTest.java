package edu.stocksim.shared.domain;

import edu.stocksim.shared.messaging.Json;
import org.junit.jupiter.api.Test;

import static edu.stocksim.shared.domain.BarInterval.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BarIntervalTest {

    @Test
    void intervalRulesMatchArchitecture() {
        assertThat(allowedFor(TradingIntent.LONG_TERM)).containsExactly(DAY_1);
        assertThat(allowedFor(TradingIntent.SHORT_TERM)).containsExactlyInAnyOrder(HOUR_1, DAY_1);
        assertThat(allowedFor(TradingIntent.DAY_TRADING))
                .containsExactlyInAnyOrder(MIN_1, MIN_5, MIN_15, HOUR_1);
    }

    @Test
    void dayTradingRejectsDailyBars() {
        assertThat(DAY_1.suits(TradingIntent.DAY_TRADING)).isFalse();
        assertThat(MIN_5.suits(TradingIntent.DAY_TRADING)).isTrue();
    }

    @Test
    void onlyDailyIsNotIntraday() {
        assertThat(DAY_1.isIntraday()).isFalse();
        assertThat(MIN_1.isIntraday()).isTrue();
        assertThat(HOUR_1.isIntraday()).isTrue();
    }

    @Test
    void parsesCodesAndNames() {
        assertThat(fromCode("15m")).isEqualTo(MIN_15);
        assertThat(fromCode("HOUR_1")).isEqualTo(HOUR_1);
        assertThatThrownBy(() -> fromCode("2h")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sessionConfigReadsArchitectureFieldNames() throws Exception {
        String json = """
                {"balance":10000,"mode":"HISTORICAL","intent":"DAY_TRADING","interval":"5m",
                 "tickers":["AAPL"],"start_date":"2024-01-02T14:30:00Z",
                 "end_date":"2024-01-03T21:00:00Z","strategy":"momentum"}""";
        SessionConfig c = Json.mapper().readValue(json, SessionConfig.class);
        assertThat(c.interval()).isEqualTo(MIN_5);
        assertThat(c.startingBalance()).isEqualTo(10000);
        assertThat(c.strategyName()).isEqualTo("momentum");
        assertThat(c.startDate()).isNotNull();
        assertThat(Json.mapper().writeValueAsString(c)).contains("\"interval\":\"5m\"");
    }
}
