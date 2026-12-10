package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.trading.Bars;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** TEMPLATE METHOD: the workflow is fixed; each screener ranks by its own checks and score. */
class StockScreenerTest {

    @Test
    void screenIsTheFinalTemplateMethod() throws Exception {
        assertThat(Modifier.isFinal(StockScreener.class.getMethod("screen", Map.class).getModifiers())).isTrue();
    }

    @Test
    void longTermKeepsLiquidUptrendsAndRanksByTrendStrength() {
        Map<String, List<PriceBar>> h = new LinkedHashMap<>();
        h.put("SLOW", Bars.trend("SLOW", 60, 100, 0.2, 1_000_000));
        h.put("FAST", Bars.trend("FAST", 60, 100, 1.0, 1_000_000));
        h.put("DOWN", Bars.trend("DOWN", 60, 200, -1.0, 1_000_000));     // fails trend
        h.put("THIN", Bars.trend("THIN", 60, 100, 2.0, 10_000));         // fails liquidity
        h.put("PENNY", Bars.trend("PENNY", 60, 1, 0.01, 1_000_000));     // fails price range

        List<StockCandidate> ranked = new LongTermScreener().screen(h);

        assertThat(ranked).extracting(StockCandidate::ticker).containsExactly("FAST", "SLOW");
        assertThat(ranked.get(0).score()).isGreaterThan(ranked.get(1).score());
    }

    @Test
    void longTermNeedsFiftyBarsOfHistory() {
        Map<String, List<PriceBar>> h = Map.of("NEW", Bars.trend("NEW", 30, 100, 1, 1_000_000));
        assertThat(new LongTermScreener().screen(h)).isEmpty();
    }

    @Test
    void shortTermRanksByMomentum() {
        Map<String, List<PriceBar>> h = new LinkedHashMap<>();
        h.put("STEADY", Bars.trend("STEADY", 25, 100, 0.5, 100_000));
        h.put("ROCKET", Bars.trend("ROCKET", 25, 100, 3.0, 100_000));
        h.put("THIN", Bars.trend("THIN", 25, 100, 5.0, 1_000));

        assertThat(new ShortTermScreener().screen(h)).extracting(StockCandidate::ticker)
                .containsExactly("ROCKET", "STEADY");
    }

    @Test
    void dayTradingRanksByMovementTimesRelativeVolume() {
        Map<String, List<PriceBar>> h = new LinkedHashMap<>();
        h.put("CALM", Bars.trend("CALM", 25, 50, 0.1, 10_000, 0.002));
        h.put("WILD", Bars.trend("WILD", 25, 50, 0.1, 10_000, 0.02));

        assertThat(new DayTradingScreener().screen(h)).extracting(StockCandidate::ticker)
                .containsExactly("WILD", "CALM");
    }

    @Test
    void tiesAreRankedByTicker() {
        Map<String, List<PriceBar>> h = new LinkedHashMap<>();
        h.put("B", Bars.trend("B", 25, 100, 1, 100_000));
        h.put("A", Bars.trend("A", 25, 100, 1, 100_000));
        assertThat(new ShortTermScreener().screen(h)).extracting(StockCandidate::ticker).containsExactly("A", "B");
    }

    @Test
    void factoryPicksTheScreenerForTheIntent() {
        ScreenerFactory f = new ScreenerFactory();
        assertThat(f.forIntent(TradingIntent.LONG_TERM)).isInstanceOf(LongTermScreener.class);
        assertThat(f.forIntent(TradingIntent.SHORT_TERM)).isInstanceOf(ShortTermScreener.class);
        assertThat(f.forIntent(TradingIntent.DAY_TRADING)).isInstanceOf(DayTradingScreener.class);
    }
}
