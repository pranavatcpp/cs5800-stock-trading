package edu.stocksim.portfolio.order;

import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.observer.TradeObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** OBSERVER: an audit log line for every executed order. */
public class TradeLogger implements TradeObserver {

    private static final Logger audit = LoggerFactory.getLogger("AUDIT");

    @Override
    public void onTrade(Trade t) {
        audit.info("session={} order={} {} {} {} x {} @ {} at {} cashAfter={}", t.sessionId(), t.orderId(),
                t.status(), t.side(), t.ticker(), t.quantity(), t.price(), t.simTime(), t.cashAfter());
    }
}
