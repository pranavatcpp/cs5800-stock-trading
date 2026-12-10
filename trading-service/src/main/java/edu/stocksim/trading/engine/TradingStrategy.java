package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.Signal;

/** STRATEGY: the swappable buy / hold / sell algorithm. */
public interface TradingStrategy {
    Signal decide(MarketContext ctx);
}
