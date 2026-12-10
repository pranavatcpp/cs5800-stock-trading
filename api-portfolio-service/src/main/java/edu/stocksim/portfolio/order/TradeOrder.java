package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.messages.OrderMessage;

import java.time.Instant;
import java.util.UUID;

/** COMMAND base: the data every order carries. */
public abstract class TradeOrder implements OrderCommand {

    protected final String orderId;
    protected final String sessionId;
    protected final String ticker;
    protected final int quantity;
    protected final double price;
    protected final Instant simTime;

    protected TradeOrder(String orderId, String sessionId, String ticker, int quantity, double price, Instant simTime) {
        this.orderId = orderId;
        this.sessionId = sessionId;
        this.ticker = ticker;
        this.quantity = quantity;
        this.price = price;
        this.simTime = simTime;
    }

    /** A {@code trade.orders} message as a BuyOrder or SellOrder. */
    public static TradeOrder from(OrderMessage m) {
        return m.side() == OrderSide.BUY
                ? new BuyOrder(m.orderId(), m.sessionId(), m.ticker(), m.quantity(), m.price(), m.simTime())
                : new SellOrder(m.orderId(), m.sessionId(), m.ticker(), m.quantity(), m.price(), m.simTime());
    }

    protected abstract OrderSide side();

    protected Trade trade(TradeStatus status, Portfolio p) {
        return new Trade(UUID.randomUUID().toString(), orderId, sessionId, side(), ticker, quantity, price,
                simTime, status, p.cash());
    }

    @Override
    public Trade reject(Portfolio p) {
        return trade(TradeStatus.REJECTED, p);
    }

    /** A rejection for an order whose session has no portfolio. */
    public Trade rejectedWithoutPortfolio() {
        return new Trade(UUID.randomUUID().toString(), orderId, sessionId, side(), ticker, quantity, price,
                simTime, TradeStatus.REJECTED, 0);
    }

    @Override
    public String getOrderId() {
        return orderId;
    }

    @Override
    public String getSessionId() {
        return sessionId;
    }
}
