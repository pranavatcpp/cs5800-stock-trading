package edu.stocksim.shared.domain;

/** A stock that passed screening, with its score. Shared because Portfolio caches them. */
public record StockCandidate(String ticker, double score) {
}
