package edu.stocksim.shared.failure;

import com.fasterxml.jackson.databind.JsonNode;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;

/**
 * Runs when a {@code @RabbitListener} has failed every retry. Instead of dropping the
 * message quietly, it fails the message's session (read from its {@code sessionId} field)
 * via {@code session.failed}. A message with no session id is logged at ERROR.
 * A {@code session.failed} that could not be handled (e.g. the database is down) is
 * published again unchanged, never wrapped in a new failure, so the original reason is kept
 * and is recorded once the service recovers. Never throws, so the container always moves on.
 */
public class FailSessionRecoverer implements MessageRecoverer {

    private static final Logger log = LoggerFactory.getLogger(FailSessionRecoverer.class);

    private final SessionFailureReporter reporter;

    public FailSessionRecoverer(SessionFailureReporter reporter) {
        this.reporter = reporter;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        try {
            String queue = message.getMessageProperties().getConsumerQueue();
            String key = message.getMessageProperties().getReceivedRoutingKey();
            if (RabbitTopology.SESSION_FAILED.equals(key)) {
                requeueFailure(message, queue, cause);
                return;
            }
            String sessionId = sessionIdOf(message.getBody());
            String what = "could not handle " + (key == null ? "a message" : key)
                    + (queue == null ? "" : " on " + queue);
            if (sessionId == null) {
                log.error("{} and it names no session; dropping it: {}", what,
                        new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8), cause);
                return;
            }
            reporter.report(sessionId, SessionFailureReporter.describe(what, cause), cause);
        } catch (RuntimeException e) {
            log.error("Recoverer failed while reporting a failed message", e);
        }
    }

    private void requeueFailure(Message message, String queue, Throwable cause) {
        SessionFailedMessage failure;
        try {
            failure = Json.read(message.getBody(), SessionFailedMessage.class);
        } catch (RuntimeException unreadable) {
            log.error("Dropping an unreadable session.failed on {}", queue, cause);
            return;
        }
        log.error("Could not record the failure of session {} on {} ({}: {}); publishing it again",
                failure.sessionId(), queue, failure.service(), failure.reason(), cause);
        reporter.republish(failure);
    }

    /** The top-level {@code sessionId} of a JSON body, or null. */
    public static String sessionIdOf(byte[] body) {
        try {
            JsonNode id = Json.mapper().readTree(body).path("sessionId");
            return id.isTextual() && !id.asText().isBlank() ? id.asText() : null;
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }
}
