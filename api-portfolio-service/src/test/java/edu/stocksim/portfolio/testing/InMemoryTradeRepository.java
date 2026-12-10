package edu.stocksim.portfolio.testing;

import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.shared.domain.Trade;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory {@link TradeRepository} with the same UNIQUE(order_id) rule as the table. */
public class InMemoryTradeRepository implements TradeRepository {

    private final Map<String, Trade> byOrderId = new ConcurrentHashMap<>();
    private final List<Trade> all = new CopyOnWriteArrayList<>();

    @Override
    public Trade findByOrderId(String orderId) {
        return byOrderId.get(orderId);
    }

    @Override
    public synchronized void save(Trade t) {
        if (byOrderId.putIfAbsent(t.orderId(), t) != null) {
            throw new DataIntegrityViolationException("duplicate order_id " + t.orderId());
        }
        all.add(t);
    }

    @Override
    public List<Trade> findBySession(String sessionId) {
        List<Trade> list = new ArrayList<>(all.stream().filter(t -> t.sessionId().equals(sessionId)).toList());
        list.sort(Comparator.comparing(Trade::simTime, Comparator.nullsLast(Comparator.naturalOrder())));
        return list;
    }

    public int count() {
        return all.size();
    }
}
