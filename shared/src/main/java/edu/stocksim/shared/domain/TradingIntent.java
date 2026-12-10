package edu.stocksim.shared.domain;

/** The user's intent; it decides the screener and which bar intervals are allowed. */
public enum TradingIntent {
    LONG_TERM,
    SHORT_TERM,
    DAY_TRADING
}
