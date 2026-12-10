package edu.stocksim.shared.domain;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The strategy names and rule types every service agrees on. API &amp; Portfolio uses this to
 * reject a bad session with 400 before it starts; the Trading Service's RuleFactory builds
 * exactly these types (a test there checks that the two lists match).
 */
public final class StrategySpecs {

    public static final String MA_CROSSOVER = "ma-crossover";
    public static final String MOMENTUM = "momentum";
    public static final String CUSTOM = "custom";

    public static final Set<String> NAMES = Set.of(MA_CROSSOVER, "moving-average-crossover", MOMENTUM, CUSTOM);

    /** Leaf rule types and their required params. AND / OR are the groups. */
    public static final Map<String, List<String>> LEAF_PARAMS = Map.of(
            "PRICE_DROP", List.of("pct"),
            "VOLUME_INCREASE", List.of("pct"),
            "MOMENTUM_IMPROVES", List.of("period"),
            "MOMENTUM_ABOVE", List.of("period"),
            "MOMENTUM_BELOW", List.of("period"),
            "SMA_CROSS_ABOVE", List.of("short", "long"),
            "SMA_CROSS_BELOW", List.of("short", "long"));

    public static final Set<String> GROUPS = Set.of("AND", "OR");

    /** Params counted in bars: whole numbers >= 1 (a period of 2.5 bars means nothing). */
    public static final Set<String> WHOLE_PARAMS = Set.of("period", "lookback", "short", "long");

    private StrategySpecs() {
    }

    /** Normalized name (lower case; default ma-crossover). Throws IllegalArgumentException if invalid. */
    public static String validate(String strategyName, Rules rules) {
        String name = strategyName == null || strategyName.isBlank()
                ? MA_CROSSOVER : strategyName.trim().toLowerCase(Locale.ROOT);
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("unknown strategy '" + strategyName
                    + "' (use " + MA_CROSSOVER + ", " + MOMENTUM + " or " + CUSTOM + ")");
        }
        if (name.equals(CUSTOM)) {
            if (rules == null || rules.buy() == null || rules.sell() == null) {
                throw new IllegalArgumentException("custom strategy needs rules.buy and rules.sell");
            }
            validateRule(rules.buy(), "rules.buy");
            validateRule(rules.sell(), "rules.sell");
        }
        return name;
    }

    public static void validateRule(RuleSpec spec, String path) {
        if (spec == null || spec.type() == null || spec.type().isBlank()) {
            throw new IllegalArgumentException(path + ": rule type is required");
        }
        String type = spec.type().toUpperCase(Locale.ROOT);
        if (GROUPS.contains(type)) {
            if (spec.children().isEmpty()) {
                throw new IllegalArgumentException(path + ": " + type + " needs at least one child rule");
            }
            for (int i = 0; i < spec.children().size(); i++) {
                validateRule(spec.children().get(i), path + "." + type + "[" + i + "]");
            }
            return;
        }
        List<String> required = LEAF_PARAMS.get(type);
        if (required == null) {
            throw new IllegalArgumentException(path + ": unknown rule type '" + spec.type() + "'");
        }
        for (String p : required) {
            if (!spec.params().containsKey(p)) {
                throw new IllegalArgumentException(path + ": " + type + " needs param '" + p + "'");
            }
        }
        spec.params().forEach((name, value) -> {
            if (value == null || !Double.isFinite(value)) {
                throw new IllegalArgumentException(path + ": " + type + " param '" + name + "' must be a number");
            }
            if (WHOLE_PARAMS.contains(name) && (value < 1 || value != Math.rint(value))) {
                throw new IllegalArgumentException(path + ": " + type + " param '" + name
                        + "' must be a whole number >= 1");
            }
            if (name.equals("pct") && value < 0) {
                throw new IllegalArgumentException(path + ": " + type + " param 'pct' must be >= 0");
            }
        });
        if (type.startsWith("SMA_CROSS") && spec.params().get("short") >= spec.params().get("long")) {
            throw new IllegalArgumentException(path + ": " + type + " short must be less than long");
        }
    }
}
