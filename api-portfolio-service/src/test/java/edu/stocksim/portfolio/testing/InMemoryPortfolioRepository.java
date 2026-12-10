package edu.stocksim.portfolio.testing;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.shared.domain.SessionConfig;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@link PortfolioRepository}. Stores copies, like a database: changes to a loaded
 * portfolio are kept only once {@link #save} is called.
 */
public class InMemoryPortfolioRepository implements PortfolioRepository {

    private final Map<String, SessionConfig> sessions = new ConcurrentHashMap<>();
    private final Map<String, Portfolio> portfolios = new ConcurrentHashMap<>();

    @Override
    public void create(SessionConfig config) {
        sessions.put(config.sessionId(), config);
        portfolios.put(config.sessionId(), Portfolio.opening(config.sessionId(), config.startingBalance()));
    }

    @Override
    public Portfolio load(String sessionId) {
        Portfolio p = portfolios.get(sessionId);
        return p == null ? null : copy(p);
    }

    @Override
    public void save(Portfolio p) {
        portfolios.put(p.sessionId(), copy(p));
    }

    @Override
    public Optional<SessionConfig> findSession(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    private static Portfolio copy(Portfolio p) {
        return new Portfolio(p.sessionId(), p.cash(), p.realizedPnl(), p.positions());
    }
}
