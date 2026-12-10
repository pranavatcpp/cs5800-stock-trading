package edu.stocksim.trading.rules;

import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.StrategySpecs;

import java.util.Locale;
import java.util.Map;

/**
 * Builds a Composite rule tree from the JSON {@link RuleSpec} sent with {@code POST /sessions}.
 * <pre>
 * AND / OR                   children: 1 or more rules
 * PRICE_DROP                 pct, lookback=1
 * VOLUME_INCREASE            pct, period=5
 * MOMENTUM_IMPROVES          period
 * MOMENTUM_ABOVE / _BELOW     period, threshold=0
 * SMA_CROSS_ABOVE / _BELOW   short, long
 * </pre>
 * Periods are whole numbers of bars (&gt;= 1) and pct is &gt;= 0; an invalid spec throws
 * {@link IllegalArgumentException} with a readable message (see {@link StrategySpecs}).
 */
public class RuleFactory {

    public TradingCondition fromSpec(RuleSpec spec) {
        // Same validation API & Portfolio applies before accepting the session (one source of truth).
        StrategySpecs.validateRule(spec, "rule");
        return build(spec);
    }

    private TradingCondition build(RuleSpec spec) {
        String type = spec.type().toUpperCase(Locale.ROOT);
        Map<String, Double> p = spec.params();
        return switch (type) {
            case "AND" -> fill(new AndCondition(), spec);
            case "OR" -> fill(new OrCondition(), spec);
            case "PRICE_DROP" -> new PriceDropCondition(p.get("pct"), whole(p, "lookback", 1));
            case "VOLUME_INCREASE" -> new VolumeIncreaseCondition(p.get("pct"), whole(p, "period", 5));
            case "MOMENTUM_IMPROVES" -> new MomentumImprovesCondition(whole(p, "period", 0));
            case "MOMENTUM_ABOVE" -> new MomentumAboveCondition(whole(p, "period", 0), p.getOrDefault("threshold", 0.0));
            case "MOMENTUM_BELOW" -> new MomentumBelowCondition(whole(p, "period", 0), p.getOrDefault("threshold", 0.0));
            case "SMA_CROSS_ABOVE" -> new SmaCrossCondition(whole(p, "short", 0), whole(p, "long", 0), true);
            case "SMA_CROSS_BELOW" -> new SmaCrossCondition(whole(p, "short", 0), whole(p, "long", 0), false);
            default -> throw new IllegalArgumentException("unknown rule type: " + spec.type());
        };
    }

    private CompositeCondition fill(CompositeCondition group, RuleSpec spec) {
        if (spec.children().isEmpty()) {
            throw new IllegalArgumentException(spec.type() + " needs at least one child rule");
        }
        spec.children().forEach(child -> group.add(build(child)));
        return group;
    }

    /** A validated whole-number param (StrategySpecs already rejected fractions and values < 1). */
    private static int whole(Map<String, Double> p, String name, int dflt) {
        Double v = p.get(name);
        return v == null ? dflt : v.intValue();
    }
}
