package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;

import java.time.Instant;

/** COMMAND: buy, or REJECTED if it costs more than the available cash (or the price is invalid). */
public class BuyOrder extends TradeOrder {

    public BuyOrder(String orderId, String sessionId, String ticker, int quantity, double price, Instant simTime) {
        super(orderId, sessionId, ticker, quantity, price, simTime);
    }

    @Override
    public Trade execute(Portfolio p) {
        if (!p.canBuy(quantity, price)) {
            return trade(TradeStatus.REJECTED, p);
        }
        p.buy(ticker, quantity, price);
        return trade(TradeStatus.FILLED, p);
    }

    @Override
    protected OrderSide side() {
        return OrderSide.BUY;
    }
}
