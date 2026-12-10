package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.shared.domain.Trade;

/**
 * COMMAND: a buy or sell request as an object, so it can be queued (RabbitMQ), executed
 * ({@link OrderExecutor}) and logged (the trades table and {@code TradeLogger}).
 */
public interface OrderCommand {

    /** Applies the order to the portfolio; returns a FILLED or REJECTED trade. */
    Trade execute(Portfolio p);

    String getOrderId();

    String getSessionId();
}
