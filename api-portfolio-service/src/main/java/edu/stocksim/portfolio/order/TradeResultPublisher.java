package edu.stocksim.portfolio.order;

import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.TradeObserver;

/** OBSERVER: sends each executed order's result back to the Trading Service. */
public class TradeResultPublisher implements TradeObserver {

    private final MessagePublisher publisher;

    public TradeResultPublisher(MessagePublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public void onTrade(Trade trade) {
        publisher.publish(RabbitTopology.TRADE_RESULT, trade);
    }
}
