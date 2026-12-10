package edu.stocksim.portfolio.domain;

/** Shares of one stock held in a portfolio, at their weighted average cost. */
public record Position(String ticker, int quantity, double avgCost) {
}
