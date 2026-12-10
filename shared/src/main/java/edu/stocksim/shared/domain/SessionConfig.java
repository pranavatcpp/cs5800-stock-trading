package edu.stocksim.shared.domain;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.time.Instant;
import java.util.List;

/**
 * Body of {@code POST /sessions} and payload of {@code session.started}.
 * Snake-case aliases accept the field names used in architecture.md.
 */
public record SessionConfig(
        String sessionId,
        TradingMode mode,
        TradingIntent intent,
        BarInterval interval,
        List<String> tickers,
        @JsonAlias("start_date") Instant startDate,
        @JsonAlias("end_date") Instant endDate,
        @JsonAlias({"balance", "starting_balance"}) double startingBalance,
        @JsonAlias({"strategy", "strategy_name"}) String strategyName,
        Rules rules) {

    public SessionConfig {
        tickers = tickers == null ? List.of() : List.copyOf(tickers);
    }

    /** A copy with the server-assigned id. */
    public SessionConfig withSessionId(String id) {
        return new SessionConfig(id, mode, intent, interval, tickers, startDate, endDate,
                startingBalance, strategyName, rules);
    }
}
