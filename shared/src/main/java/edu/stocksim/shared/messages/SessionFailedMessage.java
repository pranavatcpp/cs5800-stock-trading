package edu.stocksim.shared.messages;

import java.time.Instant;

/**
 * {@code session.failed}: a service hit an error it cannot recover from, so the session is
 * stopped everywhere. Every service listens: Trading drops the engine and releases a held
 * bar, Market Data stops publishing, API &amp; Portfolio marks the session FAILED and shows
 * {@code reason} on the dashboard.
 *
 * @param service the service that failed (e.g. "trading-service")
 */
public record SessionFailedMessage(String sessionId, String service, String reason, Instant failedAt) {
}
