package edu.stocksim.shared.observer;

import edu.stocksim.shared.domain.Trade;

/** OBSERVER: notified after an order has been executed (filled or rejected). */
public interface TradeObserver {
    void onTrade(Trade trade);
}
