package edu.stocksim.shared.failure;

import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.function.Consumer;

/**
 * Makes a session's failure loud: logs it at ERROR and publishes {@code session.failed} so
 * every service stops the session and the dashboard shows the reason. Never throws, so it
 * is safe to call from catch blocks and finally paths.
 */
public class SessionFailureReporter {

    private static final Logger log = LoggerFactory.getLogger(SessionFailureReporter.class);
    static final int MAX_REASON = 1000;

    private final MessagePublisher publisher;
    private final String service;
    private final Clock clock;
    private final Consumer<SessionFailedMessage> local;

    public SessionFailureReporter(MessagePublisher publisher, String service) {
        this(publisher, service, Clock.systemUTC(), m -> { });
    }

    /**
     * @param local runs before publishing, for a service that records the failure itself
     *              (API &amp; Portfolio stores it even if the broker is down). Must not throw;
     *              if it does, the error is logged and the failure is still published.
     */
    public SessionFailureReporter(MessagePublisher publisher, String service, Clock clock,
                                  Consumer<SessionFailedMessage> local) {
        this.publisher = publisher;
        this.service = service;
        this.clock = clock;
        this.local = local;
    }

    /** Logs and publishes; returns the message sent (or that would have been sent). */
    public SessionFailedMessage report(String sessionId, String reason, Throwable cause) {
        SessionFailedMessage msg = new SessionFailedMessage(sessionId, service, truncate(reason), clock.instant());
        log.error("SESSION FAILED {} ({}): {}", sessionId, service, msg.reason(), cause);
        try {
            local.accept(msg);
        } catch (RuntimeException e) {
            log.error("Could not record the failure of session {} locally", sessionId, e);
        }
        try {
            publisher.publish(RabbitTopology.SESSION_FAILED, msg);
        } catch (RuntimeException e) {
            log.error("Could not publish session.failed for {}; other services will not know it stopped",
                    sessionId, e);
        }
        return msg;
    }

    /**
     * Publishes an existing failure again, unchanged (used when a service could not record it
     * yet, e.g. its database is down), so the original reason is the one that is kept.
     */
    public void republish(SessionFailedMessage msg) {
        try {
            publisher.publish(RabbitTopology.SESSION_FAILED, msg);
        } catch (RuntimeException e) {
            log.error("Could not re-publish session.failed for {}", msg.sessionId(), e);
        }
    }

    public String service() {
        return service;
    }

    /** "What failed: why", from an exception, for a human reading the dashboard. */
    public static String describe(String what, Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String detail = root.getMessage() == null ? root.getClass().getSimpleName()
                : root.getClass().getSimpleName() + ": " + root.getMessage();
        return what + ": " + detail;
    }

    private static String truncate(String s) {
        if (s == null || s.isBlank()) {
            return "unknown error";
        }
        return s.length() <= MAX_REASON ? s : s.substring(0, MAX_REASON - 1) + "…";
    }
}
