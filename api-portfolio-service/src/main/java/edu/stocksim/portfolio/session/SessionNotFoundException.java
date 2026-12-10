package edu.stocksim.portfolio.session;

/** No such session (HTTP 404). */
public class SessionNotFoundException extends RuntimeException {
    public SessionNotFoundException(String sessionId) {
        super("session not found: " + sessionId);
    }
}
