package edu.stocksim.shared.domain;

import java.time.Instant;

/**
 * The result of executing one order: a row of the trades table and the payload of
 * {@code trade.result}. {@code sessionId} and {@code simTime} are additions to the UML
 * (the data model already has them).
 */
public record Trade(
        String tradeId,
        String orderId,
        String sessionId,
        OrderSide side,
        String ticker,
        int quantity,
        double price,
        Instant simTime,
        TradeStatus status,
        double cashAfter) {
}
