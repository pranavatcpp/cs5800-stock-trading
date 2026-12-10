package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;

import java.time.Instant;

/** COMMAND: sell, or REJECTED if it is more shares than are held (or the price is invalid). */
public class SellOrder extends TradeOrder {

    public SellOrder(String orderId, String sessionId, String ticker, int quantity, double price, Instant simTime) {
        super(orderId, sessionId, ticker, quantity, price, simTime);
    }

    @Override
    public Trade execute(Portfolio p) {
        if (!p.canSell(ticker, quantity, price)) {
            return trade(TradeStatus.REJECTED, p);
        }
        p.sell(ticker, quantity, price);
        return trade(TradeStatus.FILLED, p);
    }

    @Override
    protected OrderSide side() {
        return OrderSide.SELL;
    }
}
