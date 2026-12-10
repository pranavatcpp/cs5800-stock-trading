package edu.stocksim.portfolio.domain;

import edu.stocksim.shared.domain.Trade;

import java.util.List;

/** The trades table: every executed order, filled or rejected. */
public interface TradeRepository {

    /** The trade for this order id, or null if it has not been executed. */
    Trade findByOrderId(String orderId);

    void save(Trade t);

    /** Trade history in simulation-time order. */
    List<Trade> findBySession(String sessionId);
}
