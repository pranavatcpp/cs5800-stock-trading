package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.Signal;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.trading.Bars;
import edu.stocksim.trading.rules.RuleFactory;
import edu.stocksim.trading.rules.TradingCondition;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** STRATEGY: each strategy returns the right signal, and owned stocks only ever get a sell check. */
class StrategyTest {

    static final TradingCondition TRUE = ctx -> true;
    static final TradingCondition FALSE = ctx -> false;

    private static final MarketContext NOT_OWNED = Bars.ctx(Bars.closes("A", 10));
    private static final MarketContext OWNED = Bars.owned(Bars.closes("A", 10), 5);

    @Test
    void ownedStockUsesOnlyTheSellRule() {
        assertThat(new CustomRuleStrategy(TRUE, TRUE).decide(OWNED)).isEqualTo(Signal.SELL);
        assertThat(new CustomRuleStrategy(TRUE, FALSE).decide(OWNED)).isEqualTo(Signal.HOLD);
    }

    @Test
    void notOwnedStockUsesOnlyTheBuyRule() {
        assertThat(new CustomRuleStrategy(TRUE, TRUE).decide(NOT_OWNED)).isEqualTo(Signal.BUY);
        assertThat(new CustomRuleStrategy(FALSE, TRUE).decide(NOT_OWNED)).isEqualTo(Signal.HOLD);
    }

    @Test
    void movingAverageCrossover() {
        MovingAverageCrossoverStrategy s = new MovingAverageCrossoverStrategy(2, 4);
        // sma2 10 -> 11 crosses above sma4 10 -> 10.5
        assertThat(s.decide(Bars.ctx(Bars.closes("A", 10, 10, 10, 10, 12)))).isEqualTo(Signal.BUY);
        // already above on the previous bar: no new cross
        assertThat(s.decide(Bars.ctx(Bars.closes("A", 10, 10, 10, 10, 12, 13)))).isEqualTo(Signal.HOLD);
        // owned: sma2 12 -> 10.5 crosses below sma4 12 -> 11.25
        assertThat(s.decide(Bars.owned(Bars.closes("A", 12, 12, 12, 12, 9), 3))).isEqualTo(Signal.SELL);
        // too little history
        assertThat(s.decide(Bars.ctx(Bars.closes("A", 10, 12)))).isEqualTo(Signal.HOLD);
    }

    @Test
    void momentum() {
        MomentumStrategy s = new MomentumStrategy(2);
        // momentum(2): now 102/95-1 > 0, one bar ago 98/100-1 < 0 -> positive and improving
        assertThat(s.decide(Bars.ctx(Bars.closes("A", 100, 95, 98, 102)))).isEqualTo(Signal.BUY);
        // improving but still negative -> no buy
        assertThat(s.decide(Bars.ctx(Bars.closes("A", 100, 100, 90, 95)))).isEqualTo(Signal.HOLD);
        // owned and momentum turned negative -> sell
        assertThat(s.decide(Bars.owned(Bars.closes("A", 100, 105, 103, 99), 1))).isEqualTo(Signal.SELL);
        assertThat(s.decide(Bars.owned(Bars.closes("A", 100, 105, 103, 110), 1))).isEqualTo(Signal.HOLD);
    }

    /** Too little history: every strategy, for every intent, owned or not, says HOLD and never throws. */
    @Test
    void insufficientHistoryHoldsInsteadOfCrashing() {
        StrategyFactory f = new StrategyFactory(new RuleFactory());
        Rules custom = new Rules(
                new RuleSpec("AND", null, java.util.List.of(
                        new RuleSpec("PRICE_DROP", Map.of("pct", 0.0, "lookback", 5.0), null),
                        new RuleSpec("VOLUME_INCREASE", Map.of("pct", 0.0, "period", 5.0), null),
                        new RuleSpec("MOMENTUM_IMPROVES", Map.of("period", 5.0), null),
                        new RuleSpec("MOMENTUM_ABOVE", Map.of("period", 5.0, "threshold", -1.0), null),
                        new RuleSpec("SMA_CROSS_ABOVE", Map.of("short", 2.0, "long", 5.0), null))),
                new RuleSpec("OR", null, java.util.List.of(
                        new RuleSpec("MOMENTUM_BELOW", Map.of("period", 5.0, "threshold", 1.0), null),
                        new RuleSpec("SMA_CROSS_BELOW", Map.of("short", 2.0, "long", 5.0), null))));
        for (TradingIntent intent : TradingIntent.values()) {
            for (String name : java.util.List.of("ma-crossover", "momentum", "custom")) {
                TradingStrategy s = f.create(name, intent, custom);
                for (int n = 1; n <= 3; n++) {
                    double[] closes = new double[n];
                    java.util.Arrays.fill(closes, 50);
                    assertThat(s.decide(Bars.ctx(Bars.closes("A", closes)))).as(name + "/" + intent + "/" + n)
                            .isEqualTo(Signal.HOLD);
                    assertThat(s.decide(Bars.owned(Bars.closes("A", closes), 7))).as(name + "/" + intent + "/owned/" + n)
                            .isEqualTo(Signal.HOLD);
                }
            }
        }
    }

    @Test
    void factoryAdaptsBuiltInsToTheIntent() {
        StrategyFactory f = new StrategyFactory(new RuleFactory());
        assertThat(f.create("ma-crossover", TradingIntent.LONG_TERM, null))
                .isInstanceOfSatisfying(MovingAverageCrossoverStrategy.class,
                        m -> assertThat(new int[]{m.shortPeriod(), m.longPeriod()}).containsExactly(20, 50));
        assertThat(f.create("MA-CROSSOVER", TradingIntent.DAY_TRADING, null))
                .isInstanceOfSatisfying(MovingAverageCrossoverStrategy.class,
                        m -> assertThat(m.shortPeriod()).isEqualTo(5));
        assertThat(f.create("momentum", TradingIntent.SHORT_TERM, null))
                .isInstanceOfSatisfying(MomentumStrategy.class, m -> assertThat(m.lookback()).isEqualTo(10));
        assertThat(f.create(null, TradingIntent.LONG_TERM, null)).isInstanceOf(MovingAverageCrossoverStrategy.class);
    }

    @Test
    void factoryBuildsCustomRulesAndRejectsMissingOnes() {
        StrategyFactory f = new StrategyFactory(new RuleFactory());
        Rules rules = new Rules(
                new RuleSpec("PRICE_DROP", Map.of("pct", 2.0), null),
                new RuleSpec("MOMENTUM_BELOW", Map.of("period", 3.0), null));
        TradingStrategy s = f.create("custom", TradingIntent.SHORT_TERM, rules);
        assertThat(s).hasToString("CustomRuleStrategy{buy=PriceDrop(2.0%, 1), sell=MomentumBelow(3, 0.0)}");

        assertThatThrownBy(() -> f.create("custom", TradingIntent.SHORT_TERM, null))
                .hasMessageContaining("rules.buy and rules.sell");
        assertThatThrownBy(() -> f.create("random", TradingIntent.SHORT_TERM, null))
                .hasMessageContaining("unknown strategy");
    }
}
