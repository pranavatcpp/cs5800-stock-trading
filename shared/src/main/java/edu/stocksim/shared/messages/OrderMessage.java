package edu.stocksim.shared.messages;

import edu.stocksim.shared.domain.OrderSide;

import java.time.Instant;

/**
 * {@code trade.orders}: an order from Trading. {@code orderId} is
 * session|ticker|barTime|side, so a redelivered bar re-sends the same id.
 */
public record OrderMessage(
        String orderId,
        String sessionId,
        OrderSide side,
        String ticker,
        int quantity,
        double price,
        Instant simTime) {

    public static String orderId(String sessionId, String ticker, Instant barTime, OrderSide side) {
        return sessionId + "|" + ticker + "|" + barTime + "|" + side;
    }
}
