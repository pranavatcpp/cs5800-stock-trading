package edu.stocksim.portfolio.domain;

import java.time.Instant;

/**
 * {@code GET /sessions/{id}/status}. RUNNING until any service reports {@code session.failed};
 * then FAILED, with the service that failed, why, and when. A failed session never resumes.
 */
public record SessionStatus(String sessionId, State status, String failedBy, String error, Instant failedAt) {

    public enum State { RUNNING, FAILED }

    public static SessionStatus running(String sessionId) {
        return new SessionStatus(sessionId, State.RUNNING, null, null, null);
    }
}
