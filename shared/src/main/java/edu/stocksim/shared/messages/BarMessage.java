package edu.stocksim.shared.messages;

import edu.stocksim.shared.domain.PriceBar;

/** {@code market.bars}: one bar for one session (the envelope adds the session id). */
public record BarMessage(String sessionId, PriceBar bar) {
}
