package edu.stocksim.portfolio.marketdata;

/** The Market Data Service could not be reached (HTTP 503). */
public class MarketDataUnavailableException extends RuntimeException {
    public MarketDataUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
