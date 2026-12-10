package edu.stocksim.portfolio.domain;

import edu.stocksim.shared.domain.SessionConfig;

import java.util.Optional;

/** Sessions and their portfolios. Implemented over JPA (and in memory, for tests). */
public interface PortfolioRepository {

    /** Saves the session and an opening portfolio with its starting balance. */
    void create(SessionConfig config);

    /** The portfolio, or null if the session does not exist. */
    Portfolio load(String sessionId);

    void save(Portfolio p);

    Optional<SessionConfig> findSession(String sessionId);
}
