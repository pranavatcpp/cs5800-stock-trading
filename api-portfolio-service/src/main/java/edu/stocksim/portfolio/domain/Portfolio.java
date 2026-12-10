package edu.stocksim.portfolio.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * COMMAND Receiver: a session's cash and positions. Rejects buys beyond cash, sells beyond
 * owned shares, non-positive quantities and invalid prices, so neither cash nor a position
 * can ever go negative (or NaN).
 * {@link #sell} adds to realized P&amp;L in the same transaction as the trade.
 */
public class Portfolio {

    /** Tolerance for floating-point cash comparisons (a fraction of a cent). */
    private static final double EPSILON = 1e-6;

    private final String sessionId;
    private double cash;
    private double realizedPnl;
    private final Map<String, Position> positions = new LinkedHashMap<>();

    public Portfolio(String sessionId, double cash, double realizedPnl, Map<String, Position> positions) {
        this.sessionId = sessionId;
        this.cash = cash;
        this.realizedPnl = realizedPnl;
        this.positions.putAll(positions);
    }

    public static Portfolio opening(String sessionId, double startingBalance) {
        return new Portfolio(sessionId, startingBalance, 0, Map.of());
    }

    /** A usable fill price: finite and above zero (no NaN, infinity, zero or negative prices). */
    public static boolean isValidPrice(double price) {
        return Double.isFinite(price) && price > 0;
    }

    public boolean canBuy(int qty, double price) {
        return qty > 0 && isValidPrice(price) && qty * price <= cash + EPSILON;
    }

    public boolean canSell(String ticker, int qty, double price) {
        Position p = positions.get(ticker);
        return qty > 0 && isValidPrice(price) && p != null && p.quantity() >= qty;
    }

    public void buy(String ticker, int qty, double price) {
        if (!canBuy(qty, price)) {
            throw new IllegalStateException("cannot buy " + qty + " " + ticker + " @ " + price + " with cash " + cash);
        }
        cash = Math.max(0, cash - qty * price);
        Position old = positions.get(ticker);
        int newQty = (old == null ? 0 : old.quantity()) + qty;
        double cost = (old == null ? 0 : old.quantity() * old.avgCost()) + qty * price;
        positions.put(ticker, new Position(ticker, newQty, cost / newQty));
    }

    public void sell(String ticker, int qty, double price) {
        if (!canSell(ticker, qty, price)) {
            throw new IllegalStateException("cannot sell " + qty + " " + ticker + " @ " + price);
        }
        Position old = positions.get(ticker);
        cash += qty * price;
        realizedPnl += (price - old.avgCost()) * qty;
        int left = old.quantity() - qty;
        if (left == 0) {
            positions.remove(ticker);
        } else {
            positions.put(ticker, new Position(ticker, left, old.avgCost()));
        }
    }

    public String sessionId() {
        return sessionId;
    }

    public double cash() {
        return cash;
    }

    public double realizedPnl() {
        return realizedPnl;
    }

    public Map<String, Position> positions() {
        return Collections.unmodifiableMap(positions);
    }
}
