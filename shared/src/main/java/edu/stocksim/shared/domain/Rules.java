package edu.stocksim.shared.domain;

/** A custom strategy's two rule trees. Optional: built-in strategies bring their own. */
public record Rules(RuleSpec buy, RuleSpec sell) {
}
