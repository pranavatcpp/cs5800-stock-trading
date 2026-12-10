package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.Bars;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** CHAIN OF RESPONSIBILITY: a check rejects or passes a stock forward. */
class ScreenCheckTest {

    /** Counts how often it is reached; passes or fails on demand. */
    static final class Probe extends ScreenCheck {
        final boolean result;
        int calls;

        Probe(boolean result) {
            this.result = result;
        }

        @Override
        protected boolean passes(List<PriceBar> bars) {
            calls++;
            return result;
        }
    }

    private final List<PriceBar> uptrend = Bars.trend("A", 30, 50, 1, 500_000);

    @Test
    void eachCheckPassesOrRejects() {
        assertThat(new LiquidityCheck(400_000, 20).handle(uptrend)).isTrue();
        assertThat(new LiquidityCheck(600_000, 20).handle(uptrend)).isFalse();
        assertThat(new PriceRangeCheck(5, 100).handle(uptrend)).isTrue();          // last close 79
        assertThat(new PriceRangeCheck(80, 100).handle(uptrend)).isFalse();
        assertThat(new TrendCheck(20).handle(uptrend)).isTrue();
        assertThat(new TrendCheck(20).handle(Bars.trend("A", 30, 80, -1, 500_000))).isFalse();
        assertThat(new TrendCheck(50).handle(uptrend)).isFalse();                  // too few bars
    }

    @Test
    void passesThroughTheWholeChainWhenEveryCheckPasses() {
        ScreenCheck head = new LiquidityCheck(100_000, 20);
        head.setNext(new PriceRangeCheck(5, 1000)).setNext(new TrendCheck(20));
        assertThat(head.handle(uptrend)).isTrue();
    }

    @Test
    void aRejectionStopsTheChain() {
        Probe first = new Probe(true);
        Probe failing = new Probe(false);
        Probe after = new Probe(true);
        first.setNext(failing).setNext(after);

        assertThat(first.handle(uptrend)).isFalse();
        assertThat(first.calls).isEqualTo(1);
        assertThat(failing.calls).isEqualTo(1);
        assertThat(after.calls).isZero();
    }

    @Test
    void noBarsIsARejection() {
        assertThat(new Probe(true).handle(List.of())).isFalse();
    }
}
