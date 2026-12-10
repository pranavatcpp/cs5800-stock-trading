package edu.stocksim.shared.observer;

import edu.stocksim.shared.domain.PriceBar;

/**
 * OBSERVER: notified of each incoming bar. The session id is passed alongside the bar
 * (UML gap: {@code market.bars} is shared by all sessions).
 */
public interface BarObserver {
    void onBar(String sessionId, PriceBar bar);
}
