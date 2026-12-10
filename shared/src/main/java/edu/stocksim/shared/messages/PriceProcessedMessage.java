package edu.stocksim.shared.messages;

import java.time.Instant;

/** {@code price.processed}: the close of a bar Trading has finished. */
public record PriceProcessedMessage(String sessionId, String ticker, Instant time, double close) {
}
