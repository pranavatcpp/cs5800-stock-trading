package edu.stocksim.portfolio.persistence;

import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** {@link TradeRepository} over JPA: the trades table ({@code order_id} is UNIQUE). */
@Repository
public class JpaTradeRepository implements TradeRepository {

    private final TradeJpa trades;

    JpaTradeRepository(TradeJpa trades) {
        this.trades = trades;
    }

    @Override
    public Trade findByOrderId(String orderId) {
        return trades.findByOrderId(orderId).map(JpaTradeRepository::toTrade).orElse(null);
    }

    @Override
    public void save(Trade t) {
        TradeEntity e = new TradeEntity();
        e.tradeId = t.tradeId();
        e.sessionId = t.sessionId();
        e.orderId = t.orderId();
        e.side = t.side().name();
        e.ticker = t.ticker();
        e.quantity = t.quantity();
        e.price = t.price();
        e.simTime = t.simTime();
        e.status = t.status().name();
        e.cashAfter = t.cashAfter();
        e.executedAt = Instant.now();
        trades.saveAndFlush(e);   // flush now, so a duplicate order id fails inside the transaction
    }

    @Override
    public List<Trade> findBySession(String sessionId) {
        return trades.findBySessionIdOrderBySimTimeAscExecutedAtAsc(sessionId).stream()
                .map(JpaTradeRepository::toTrade).toList();
    }

    private static Trade toTrade(TradeEntity e) {
        return new Trade(e.tradeId, e.orderId, e.sessionId, OrderSide.valueOf(e.side), e.ticker, e.quantity,
                e.price, e.simTime, TradeStatus.valueOf(e.status), e.cashAfter);
    }
}
