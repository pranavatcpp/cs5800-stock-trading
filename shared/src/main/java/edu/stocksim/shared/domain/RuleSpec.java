package edu.stocksim.shared.domain;

import java.util.List;
import java.util.Map;

/**
 * JSON form of a Composite rule tree, sent with {@code POST /sessions}. Example:
 * <pre>{"type":"AND","children":[{"type":"PRICE_DROP","params":{"pct":2}},
 *   {"type":"OR","children":[{"type":"VOLUME_INCREASE","params":{"pct":20}},
 *                            {"type":"MOMENTUM_IMPROVES","params":{"period":5}}]}]}</pre>
 */
public record RuleSpec(String type, Map<String, Double> params, List<RuleSpec> children) {

    public RuleSpec {
        params = params == null ? Map.of() : Map.copyOf(params);
        children = children == null ? List.of() : List.copyOf(children);
    }
}
