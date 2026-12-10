package edu.stocksim.marketdata.web;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingMode;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CapabilitiesControllerTest {

    /** Supports everything except 1m; echoes what it was asked in the reason. */
    static final class RecordingSource implements MarketDataSource {
        private final String name;

        RecordingSource(String name) {
            this.name = name;
        }

        @Override
        public List<PriceBar> getBars(String t, BarInterval i, Instant f, Instant to) {
            return List.of();
        }

        @Override
        public PriceBar getLatest(String t, BarInterval i) {
            return null;
        }

        @Override
        public SupportCheck supports(BarInterval i, Instant from, Instant to) {
            return i == BarInterval.MIN_1
                    ? SupportCheck.no(name + " no 1m")
                    : new SupportCheck(true, name + " " + i.code() + " " + from + " " + to);
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CapabilitiesController(Map.of(
            TradingMode.HISTORICAL, new RecordingSource("hist"),
            TradingMode.LIVE, new RecordingSource("live")))).build();

    @Test
    void routesToTheModesAdapterAndParsesDates() throws Exception {
        mvc.perform(get("/capabilities/check")
                        .param("interval", "1d").param("start", "2024-01-02")
                        .param("end", "2024-03-01T00:00:00Z").param("mode", "HISTORICAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supported").value(true))
                .andExpect(jsonPath("$.reason").value("hist 1d 2024-01-02T00:00:00Z 2024-03-01T00:00:00Z"));
    }

    @Test
    void reportsUnsupportedInterval() throws Exception {
        mvc.perform(get("/capabilities/check").param("interval", "1m").param("mode", "live"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supported").value(false))
                .andExpect(jsonPath("$.reason").value("live no 1m"));
    }

    @Test
    void badInputIsUnsupportedNotAnError() throws Exception {
        mvc.perform(get("/capabilities/check").param("interval", "2h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supported").value(false));
        mvc.perform(get("/capabilities/check").param("interval", "1d").param("start", "not-a-date"))
                .andExpect(jsonPath("$.supported").value(false));
    }
}
