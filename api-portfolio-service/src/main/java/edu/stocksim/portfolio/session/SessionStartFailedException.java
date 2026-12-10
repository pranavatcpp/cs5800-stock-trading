package edu.stocksim.portfolio.session;

/** The session was saved but could not be started (e.g. RabbitMQ is down); it is marked FAILED. */
public class SessionStartFailedException extends RuntimeException {
    public SessionStartFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
