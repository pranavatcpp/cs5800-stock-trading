package edu.stocksim.trading.screening;

import edu.stocksim.shared.domain.PriceBar;
import edu.stocksim.shared.domain.StockCandidate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * TEMPLATE METHOD: {@link #screen} is fixed (filter → score → rank); subclasses only change
 * {@link #buildChain()} (which checks, with which thresholds) and {@link #score}.
 * Screening finds stocks to <b>buy</b> only; it never decides sells.
 */
public abstract class StockScreener {

    protected ScreenCheck chain;

    /** The template method. Final, so the workflow cannot be changed by a subclass. */
    public final List<StockCandidate> screen(Map<String, List<PriceBar>> history) {
        List<StockCandidate> candidates = new ArrayList<>();
        for (String ticker : filter(history)) {
            candidates.add(new StockCandidate(ticker, score(history.get(ticker))));
        }
        return rank(candidates);
    }

    /** Step 1: tickers whose bars pass the whole chain. */
    protected List<String> filter(Map<String, List<PriceBar>> history) {
        ScreenCheck head = chain();
        List<String> passed = new ArrayList<>();
        history.forEach((ticker, bars) -> {
            if (head.handle(bars)) {
                passed.add(ticker);
            }
        });
        return passed;
    }

    /** Step 2 hook: build this intent's chain of checks. Called once, lazily. */
    protected abstract ScreenCheck buildChain();

    /** Step 2: a higher score is a better candidate for this intent. */
    protected abstract double score(List<PriceBar> bars);

    /** Step 3: best score first; ties by ticker for a stable order. Non-finite scores go last. */
    protected List<StockCandidate> rank(List<StockCandidate> candidates) {
        List<StockCandidate> ranked = new ArrayList<>(candidates);
        ranked.sort(Comparator
                .comparingDouble((StockCandidate c) -> Double.isFinite(c.score()) ? c.score() : Double.NEGATIVE_INFINITY)
                .reversed()
                .thenComparing(StockCandidate::ticker));
        return ranked;
    }

    private ScreenCheck chain() {
        if (chain == null) {
            chain = buildChain();
        }
        return chain;
    }
}
