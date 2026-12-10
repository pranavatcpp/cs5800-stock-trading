package edu.stocksim.shared.domain;

import java.time.Instant;

/** One OHLCV bar, the common format every market data adapter produces. */
public record PriceBar(
        String ticker,
        Instant time,
        BarInterval interval,
        double open,
        double high,
        double low,
        double close,
        long volume) {
}
