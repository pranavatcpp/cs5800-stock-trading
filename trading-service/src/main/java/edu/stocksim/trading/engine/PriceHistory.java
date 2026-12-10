package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.PriceBar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bars received so far, per ticker, oldest first. It only ever holds bars that have
 * already arrived, so a decision cannot use the future. A bar that is not newer than the
 * ticker's last bar (a redelivery or a duplicate) is ignored.
 */
public class PriceHistory {

    /** Enough for the longest indicator (50-bar SMA) with room to spare. */
    public static final int DEFAULT_MAX_BARS = 1_000;

    private final Map<String, List<PriceBar>> bars = new LinkedHashMap<>();
    private final int maxBars;

    public PriceHistory() {
        this(DEFAULT_MAX_BARS);
    }

    public PriceHistory(int maxBars) {
        this.maxBars = maxBars;
    }

    /** @return true if the bar was added; false if it was not newer than the last one. */
    public boolean add(PriceBar bar) {
        List<PriceBar> list = bars.computeIfAbsent(bar.ticker(), t -> new ArrayList<>());
        PriceBar last = Indicators.last(list);
        if (last != null && !bar.time().isAfter(last.time())) {
            return false;
        }
        list.add(bar);
        if (list.size() > maxBars) {
            list.remove(0);
        }
        return true;
    }

    /** Read-only view of one ticker's bars (empty if none yet). */
    public List<PriceBar> get(String ticker) {
        List<PriceBar> list = bars.get(ticker);
        return list == null ? List.of() : Collections.unmodifiableList(list);
    }

    /** Read-only views of every ticker's bars, for screening. */
    public Map<String, List<PriceBar>> all() {
        Map<String, List<PriceBar>> view = new LinkedHashMap<>();
        bars.forEach((t, list) -> view.put(t, Collections.unmodifiableList(list)));
        return view;
    }
}
