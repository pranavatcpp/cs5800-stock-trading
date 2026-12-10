package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.trading.Bars;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PriceHistoryTest {

    @Test
    void keepsBarsPerTickerInArrivalOrder() {
        PriceHistory h = new PriceHistory();
        h.add(Bars.bar("A", 0, 1, 1));
        h.add(Bars.bar("B", 0, 5, 1));
        h.add(Bars.bar("A", 1, 2, 1));
        assertThat(h.get("A")).extracting(PriceBar::close).containsExactly(1.0, 2.0);
        assertThat(h.all()).containsOnlyKeys("A", "B");
        assertThat(h.get("C")).isEmpty();
    }

    @Test
    void ignoresRedeliveredOrOlderBars() {
        PriceHistory h = new PriceHistory();
        assertThat(h.add(Bars.bar("A", 1, 2, 1))).isTrue();
        assertThat(h.add(Bars.bar("A", 1, 2, 1))).isFalse();
        assertThat(h.add(Bars.bar("A", 0, 1, 1))).isFalse();
        assertThat(h.get("A")).hasSize(1);
    }

    @Test
    void dropsTheOldestBarPastTheCap() {
        PriceHistory h = new PriceHistory(2);
        for (int d = 0; d < 3; d++) {
            h.add(Bars.bar("A", d, d, 1));
        }
        assertThat(h.get("A")).extracting(PriceBar::close).containsExactly(1.0, 2.0);
    }

    @Test
    void viewsAreReadOnly() {
        PriceHistory h = new PriceHistory();
        h.add(Bars.bar("A", 0, 1, 1));
        List<PriceBar> view = h.get("A");
        assertThatThrownBy(() -> view.add(Bars.bar("A", 5, 1, 1))).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void marketContextSeesNothingAfterTheCurrentBar() {
        List<PriceBar> bars = Bars.closes("A", 1, 2, 3);
        MarketContext ctx = Bars.ctx(bars);
        assertThat(ctx.current().close()).isEqualTo(3.0);
        assertThat(ctx.barsAgo(2).close()).isEqualTo(1.0);
        assertThat(ctx.barsAgo(3)).isNull();
        assertThat(ctx.sma(3)).isEqualTo(2.0);
        assertThat(ctx.sma(4)).isNaN();
        assertThat(ctx.momentum(2)).isEqualTo(2.0);
    }
}
