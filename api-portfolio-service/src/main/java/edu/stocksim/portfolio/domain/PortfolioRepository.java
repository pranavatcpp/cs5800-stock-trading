package edu.stocksim.portfolio.domain;

import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.messages.SessionFailedMessage;

import java.util.Optional;

/** Sessions and their portfolios. Implemented over JPA (and in memory, for tests). */
public interface PortfolioRepository {

    /** Saves the session and an opening portfolio with its starting balance. */
    void create(SessionConfig config);

    /** The portfolio, or null if the session does not exist. */
    Portfolio load(String sessionId);

    void save(Portfolio p);

    Optional<SessionConfig> findSession(String sessionId);

    /**
     * Marks the session FAILED with the failure's service, reason and time.
     * @return true if it was RUNNING; false if it had already failed (the first failure is kept)
     *         or does not exist.
     */
    boolean markFailed(SessionFailedMessage failure);

    /** RUNNING or FAILED (with why), or empty if the session does not exist. */
    Optional<SessionStatus> findStatus(String sessionId);
}
