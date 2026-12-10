package edu.stocksim.portfolio.order;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.SessionStatus;
import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.messages.OrderMessage;
import edu.stocksim.shared.messages.PriceProcessedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import edu.stocksim.shared.observer.TradeObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * COMMAND Invoker and OBSERVER Subject.
 *
 * <p>Listens on {@code portfolio.orders}, which is bound to BOTH {@code trade.orders} and
 * {@code price.processed}. Both come from Trading on one queue with one consumer, so a bar's
 * price always arrives after that bar's orders.
 *
 * <p>{@link #execute}: if the order id is already in the trades table, the stored trade is
 * re-sent (nothing executes twice, and a waiting Trading Service never gets stuck). Otherwise,
 * in ONE transaction: run the command, save the portfolio and the trade. Observers are
 * notified after the commit.
 *
 * <p>An order that was still queued when its session FAILED is not executed: it is recorded
 * as REJECTED and the portfolio is left as it was. Trades completed before the failure are
 * kept (a redelivered one still re-sends its stored result).
 */
public class OrderExecutor {

    private static final Logger log = LoggerFactory.getLogger(OrderExecutor.class);

    private final PortfolioRepository portfolios;
    private final TradeRepository trades;
    private final PerformanceTracker tracker;
    private final TransactionOperations tx;
    private final List<TradeObserver> observers = new CopyOnWriteArrayList<>();

    public OrderExecutor(PortfolioRepository portfolios, TradeRepository trades, PerformanceTracker tracker,
                         TransactionOperations tx) {
        this.portfolios = portfolios;
        this.trades = trades;
        this.tracker = tracker;
        this.tx = tx;
    }

    @RabbitListener(queues = RabbitTopology.Q_PORTFOLIO_ORDERS)
    public void onMessage(Message msg) {
        String key = msg.getMessageProperties().getReceivedRoutingKey();
        if (RabbitTopology.TRADE_ORDERS.equals(key)) {
            onOrderMessage(msg);
        } else if (RabbitTopology.PRICE_PROCESSED.equals(key)) {
            onPriceMessage(msg);
        } else {
            log.warn("Unexpected routing key {} on {}", key, RabbitTopology.Q_PORTFOLIO_ORDERS);
        }
    }

    public void onOrderMessage(Message msg) {
        execute(TradeOrder.from(Json.read(msg.getBody(), OrderMessage.class)));
    }

    public void onPriceMessage(Message msg) {
        PriceProcessedMessage p = Json.read(msg.getBody(), PriceProcessedMessage.class);
        tracker.onPriceProcessed(p.sessionId(), p.ticker(), p.time(), p.close());
    }

    public Trade execute(OrderCommand cmd) {
        Trade trade;
        try {
            trade = tx.execute(status -> executeOnce(cmd));
        } catch (DataIntegrityViolationException duplicate) {
            // A concurrent execution of the same order id won the UNIQUE constraint: re-send its result.
            trade = trades.findByOrderId(cmd.getOrderId());
            if (trade == null) {
                throw duplicate;
            }
        }
        notifyObservers(trade);
        return trade;
    }

    private Trade executeOnce(OrderCommand cmd) {
        Trade existing = trades.findByOrderId(cmd.getOrderId());
        if (existing != null) {
            log.info("Order {} already executed ({}); re-sending the result", cmd.getOrderId(), existing.status());
            return existing;
        }
        Portfolio p = portfolios.load(cmd.getSessionId());
        if (p == null) {
            log.warn("Order {} for unknown session {}; rejecting", cmd.getOrderId(), cmd.getSessionId());
            return cmd instanceof TradeOrder t ? t.rejectedWithoutPortfolio() : null;
        }
        if (hasFailed(cmd.getSessionId())) {
            log.warn("Order {} arrived after session {} FAILED; rejected without executing",
                    cmd.getOrderId(), cmd.getSessionId());
            Trade rejected = cmd.reject(p);
            trades.save(rejected);   // portfolio untouched
            return rejected;
        }
        Trade trade = cmd.execute(p);
        portfolios.save(p);
        trades.save(trade);
        return trade;
    }

    private boolean hasFailed(String sessionId) {
        return portfolios.findStatus(sessionId)
                .map(s -> s.status() == SessionStatus.State.FAILED)
                .orElse(false);
    }

    public void addObserver(TradeObserver o) {
        observers.add(o);
    }

    private void notifyObservers(Trade trade) {
        for (TradeObserver o : observers) {
            o.onTrade(trade);
        }
    }
}
