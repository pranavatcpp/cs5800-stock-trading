package edu.stocksim.trading.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** COMPOSITE: a group of conditions, itself a condition. */
public abstract class CompositeCondition implements TradingCondition {

    protected final List<TradingCondition> children = new ArrayList<>();

    public CompositeCondition add(TradingCondition c) {
        children.add(c);
        return this;
    }

    public List<TradingCondition> children() {
        return List.copyOf(children);
    }

    protected abstract String operator();

    @Override
    public String toString() {
        return children.stream().map(Object::toString)
                .collect(Collectors.joining(", ", operator() + "(", ")"));
    }
}
