package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;

import java.util.List;

/**
 * CHAIN OF RESPONSIBILITY: one screening check. {@link #handle} rejects the stock if this
 * check fails; otherwise it passes the stock to the next check, and accepts it at the end.
 */
public abstract class ScreenCheck {

    private ScreenCheck next;

    /** Links {@code next} after this check and returns it, so chains read a.setNext(b).setNext(c). */
    public ScreenCheck setNext(ScreenCheck next) {
        this.next = next;
        return next;
    }

    public final boolean handle(List<PriceBar> bars) {
        if (bars == null || bars.isEmpty() || !passes(bars)) {
            return false;
        }
        return next == null || next.handle(bars);
    }

    protected abstract boolean passes(List<PriceBar> bars);
}
