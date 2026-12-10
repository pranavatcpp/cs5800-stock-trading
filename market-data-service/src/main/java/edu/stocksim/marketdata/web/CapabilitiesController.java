package edu.stocksim.marketdata.web;

import edu.stocksim.marketdata.source.MarketDataSource;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingMode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.Map;

/**
 * {@code GET /capabilities/check?interval&start&end&mode}: called by API &amp; Portfolio
 * before it creates a session. Always 200; the body says whether the API supports it.
 * Dates may be ISO instants ({@code 2024-01-02T14:30:00Z}) or plain dates ({@code 2024-01-02}).
 */
@RestController
@RequestMapping("/capabilities")
public class CapabilitiesController {

    private final Map<TradingMode, MarketDataSource> sources;

    public CapabilitiesController(Map<TradingMode, MarketDataSource> sources) {
        this.sources = new EnumMap<>(sources);
    }

    @GetMapping("/check")
    public SupportCheck check(@RequestParam("interval") String interval,
                              @RequestParam(value = "start", required = false) String start,
                              @RequestParam(value = "end", required = false) String end,
                              @RequestParam(value = "mode", defaultValue = "HISTORICAL") String mode) {
        try {
            BarInterval i = BarInterval.fromCode(interval);
            TradingMode m = TradingMode.valueOf(mode.toUpperCase());
            return sources.get(m).supports(i, parse(start), parse(end));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return SupportCheck.no(e.getMessage());
        }
    }

    static Instant parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() == 10
                ? LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant()
                : Instant.parse(value);
    }
}
