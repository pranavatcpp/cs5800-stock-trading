package edu.stocksim.portfolio.session;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.Position;
import edu.stocksim.shared.domain.SessionConfig;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Values holdings at the latest prices Trading has FINISHED processing. Fed by
 * {@code price.processed} (same queue as trade.orders), never by market.bars, so the
 * dashboard never shows a price from the simulation's future. Holdings are re-valued even
 * when no trades happen. Prices are kept in memory, per session and ticker.
 */
public class PerformanceTracker {

    record PricePoint(Instant time, double close) {
    }

    private final Map<String, Map<String, PricePoint>> latestPrices = new ConcurrentHashMap<>();
    private final PortfolioRepository portfolios;

    public PerformanceTracker(PortfolioRepository portfolios) {
        this.portfolios = portfolios;
    }

    public void onPriceProcessed(String sessionId, String ticker, Instant time, double close) {
        latestPrices.computeIfAbsent(sessionId, s -> new ConcurrentHashMap<>())
                .merge(ticker, new PricePoint(time, close),
                        (old, neu) -> neu.time().isBefore(old.time()) ? old : neu);
    }

    /** Latest processed close, or null if Trading has not finished a bar of this ticker yet. */
    public Double latestPrice(String sessionId, String ticker) {
        PricePoint p = latestPrices.getOrDefault(sessionId, Map.of()).get(ticker);
        return p == null ? null : p.close();
    }

    /** Null if the session does not exist. */
    public PortfolioView report(String sessionId) {
        SessionConfig session = portfolios.findSession(sessionId).orElse(null);
        Portfolio p = portfolios.load(sessionId);
        if (session == null || p == null) {
            return null;
        }
        Map<String, PricePoint> prices = latestPrices.getOrDefault(sessionId, Map.of());
        List<PortfolioView.Holding> holdings = new ArrayList<>();
        double marketValue = 0, unrealized = 0;
        for (Position pos : p.positions().values()) {
            PricePoint pp = prices.get(pos.ticker());
            // A holding always has a processed price (its buy bar finishes with one); fall back to cost.
            double last = pp == null ? pos.avgCost() : pp.close();
            double value = pos.quantity() * last;
            double pnl = (last - pos.avgCost()) * pos.quantity();
            holdings.add(new PortfolioView.Holding(pos.ticker(), pos.quantity(), pos.avgCost(), last, value, pnl));
            marketValue += value;
            unrealized += pnl;
        }
        double equity = p.cash() + marketValue;
        Instant asOf = prices.values().stream().map(PricePoint::time).max(Instant::compareTo).orElse(null);
        double start = session.startingBalance();
        return new PortfolioView(sessionId, start, p.cash(), holdings, p.realizedPnl(), unrealized, equity,
                start == 0 ? 0 : (equity / start - 1) * 100, asOf);
    }
}
