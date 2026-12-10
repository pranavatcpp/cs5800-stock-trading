package edu.stocksim.portfolio.session;

/** The session request is invalid (HTTP 400). */
public class InvalidSessionException extends RuntimeException {
    public InvalidSessionException(String message) {
        super(message);
    }
}
