package edu.stocksim.trading.rules;

import edu.stocksim.shared.domain.RuleSpec;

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
 * Throws {@link IllegalArgumentException} with a readable message for an invalid spec.
 */
public class RuleFactory {

    public TradingCondition fromSpec(RuleSpec spec) {
        if (spec == null || spec.type() == null) {
            throw new IllegalArgumentException("rule type is required");
        }
        String type = spec.type().toUpperCase(Locale.ROOT);
        Map<String, Double> p = spec.params();
        return switch (type) {
            case "AND" -> fill(new AndCondition(), spec);
            case "OR" -> fill(new OrCondition(), spec);
            case "PRICE_DROP" -> new PriceDropCondition(required(p, "pct", type), intParam(p, "lookback", 1));
            case "VOLUME_INCREASE" -> new VolumeIncreaseCondition(required(p, "pct", type), intParam(p, "period", 5));
            case "MOMENTUM_IMPROVES" -> new MomentumImprovesCondition((int) required(p, "period", type));
            case "MOMENTUM_ABOVE" -> new MomentumAboveCondition((int) required(p, "period", type),
                    p.getOrDefault("threshold", 0.0));
            case "MOMENTUM_BELOW" -> new MomentumBelowCondition((int) required(p, "period", type),
                    p.getOrDefault("threshold", 0.0));
            case "SMA_CROSS_ABOVE" -> new SmaCrossCondition((int) required(p, "short", type),
                    (int) required(p, "long", type), true);
            case "SMA_CROSS_BELOW" -> new SmaCrossCondition((int) required(p, "short", type),
                    (int) required(p, "long", type), false);
            default -> throw new IllegalArgumentException("unknown rule type: " + spec.type());
        };
    }

    private CompositeCondition fill(CompositeCondition group, RuleSpec spec) {
        if (spec.children().isEmpty()) {
            throw new IllegalArgumentException(spec.type() + " needs at least one child rule");
        }
        spec.children().forEach(child -> group.add(fromSpec(child)));
        return group;
    }

    private static double required(Map<String, Double> p, String name, String type) {
        Double v = p.get(name);
        if (v == null) {
            throw new IllegalArgumentException(type + " needs param '" + name + "'");
        }
        return v;
    }

    private static int intParam(Map<String, Double> p, String name, int dflt) {
        Double v = p.get(name);
        return v == null ? dflt : v.intValue();
    }
}
