package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.TradingIntent;

/** The screener for the user's intent. */
public class ScreenerFactory {

    public StockScreener forIntent(TradingIntent intent) {
        return switch (intent) {
            case LONG_TERM -> new LongTermScreener();
            case SHORT_TERM -> new ShortTermScreener();
            case DAY_TRADING -> new DayTradingScreener();
        };
    }
}
