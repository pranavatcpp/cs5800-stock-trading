package edu.stocksim.portfolio.session;

import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Records {@code session.failed} from any service (including this one) on the session, so
 * {@code GET /sessions/{id}/status} and the dashboard show that the simulation stopped and
 * why. The first failure is kept; later ones for the same session are ignored.
 */
public class SessionFailures {

    private static final Logger log = LoggerFactory.getLogger(SessionFailures.class);

    private final PortfolioRepository portfolios;
    private final TransactionOperations tx;

    public SessionFailures(PortfolioRepository portfolios, TransactionOperations tx) {
        this.portfolios = portfolios;
        this.tx = tx;
    }

    @RabbitListener(queues = RabbitTopology.Q_PORTFOLIO_FAILURES)
    public void onSessionFailed(SessionFailedMessage msg) {
        record(msg);
    }

    /** @return true if this was the session's first failure. */
    public boolean record(SessionFailedMessage msg) {
        Boolean first = tx.execute(status -> portfolios.markFailed(msg));
        if (Boolean.TRUE.equals(first)) {
            log.error("Session {} is FAILED ({}): {}", msg.sessionId(), msg.service(), msg.reason());
            return true;
        }
        return false;
    }
}
