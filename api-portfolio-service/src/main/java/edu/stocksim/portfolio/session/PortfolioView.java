package edu.stocksim.portfolio.session;

import java.time.Instant;
import java.util.List;

/** {@code GET /sessions/{id}/portfolio}: the portfolio valued at the latest processed prices. */
public record PortfolioView(
        String sessionId,
        double startingBalance,
        double cash,
        List<Holding> holdings,
        double realizedPnl,
        double unrealizedPnl,
        double equity,
        double totalReturnPct,
        Instant pricesAsOf) {

    public record Holding(
            String ticker,
            int shares,
            double avgCost,
            double latestPrice,
            double marketValue,
            double unrealizedPnl) {
    }
}
