package edu.stocksim.trading.rules;

import edu.stocksim.trading.Bars;
import edu.stocksim.trading.engine.MarketContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** COMPOSITE: AND/OR trees evaluate correctly, and groups nest like leaves. */
class CompositeConditionTest {

    static final TradingCondition TRUE = ctx -> true;
    static final TradingCondition FALSE = ctx -> false;

    /** "buy when price drops AND (volume increases OR momentum improves)" */
    private static TradingCondition example() {
        return AndCondition.of(
                new PriceDropCondition(2),
                OrCondition.of(new VolumeIncreaseCondition(50, 3), new MomentumImprovesCondition(2)));
    }

    @Test
    void dropWithVolumeSpikeFires() {
        MarketContext ctx = Bars.ctx(Bars.of("A",
                new double[]{100, 100, 100, 100, 97}, new long[]{1000, 1000, 1000, 1000, 2000}));
        assertThat(example().evaluate(ctx)).isTrue();
    }

    @Test
    void dropWithImprovingMomentumFiresWithoutVolume() {
        // momentum(2): now 92/90-1 = +2.2%, one bar ago 95/100-1 = -5%  -> improving
        MarketContext ctx = Bars.ctx(Bars.closes("A", 100, 90, 95, 92));
        assertThat(example().evaluate(ctx)).isTrue();
    }

    @Test
    void dropAloneDoesNotFire() {
        // drop 103 -> 100.5 (-2.4%), flat volume, momentum worsening
        MarketContext ctx = Bars.ctx(Bars.closes("A", 100, 101, 102, 103, 100.5));
        assertThat(example().evaluate(ctx)).isFalse();
    }

    @Test
    void noDropDoesNotFireEvenIfTheOrBranchIsTrue() {
        MarketContext ctx = Bars.ctx(Bars.of("A",
                new double[]{100, 100, 100, 100, 100}, new long[]{1000, 1000, 1000, 1000, 5000}));
        assertThat(example().evaluate(ctx)).isFalse();
    }

    @Test
    void andOrTruthTables() {
        MarketContext ctx = Bars.ctx(Bars.closes("A", 1));
        assertThat(AndCondition.of(TRUE, TRUE).evaluate(ctx)).isTrue();
        assertThat(AndCondition.of(TRUE, FALSE).evaluate(ctx)).isFalse();
        assertThat(OrCondition.of(FALSE, TRUE).evaluate(ctx)).isTrue();
        assertThat(OrCondition.of(FALSE, FALSE).evaluate(ctx)).isFalse();
        assertThat(new AndCondition().evaluate(ctx)).isFalse();
        assertThat(new OrCondition().evaluate(ctx)).isFalse();
    }

    @Test
    void groupsNestExactlyLikeLeaves() {
        MarketContext ctx = Bars.ctx(Bars.closes("A", 1));
        TradingCondition nested = OrCondition.of(AndCondition.of(TRUE, FALSE), AndCondition.of(TRUE, OrCondition.of(TRUE)));
        assertThat(nested.evaluate(ctx)).isTrue();
    }

    @Test
    void leavesAreFalseWithoutEnoughHistory() {
        MarketContext oneBar = Bars.ctx(Bars.closes("A", 100));
        assertThat(new PriceDropCondition(0).evaluate(oneBar)).isFalse();
        assertThat(new VolumeIncreaseCondition(0).evaluate(oneBar)).isFalse();
        assertThat(new MomentumImprovesCondition(1).evaluate(oneBar)).isFalse();
        assertThat(new MomentumBelowCondition(1).evaluate(oneBar)).isFalse();
        assertThat(new SmaCrossCondition(1, 2, true).evaluate(oneBar)).isFalse();
    }
}
