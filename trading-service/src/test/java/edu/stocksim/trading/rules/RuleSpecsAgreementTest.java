package edu.stocksim.trading.rules;

import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.StrategySpecs;
import edu.stocksim.trading.engine.StrategyFactory;
import edu.stocksim.shared.domain.TradingIntent;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** What API & Portfolio accepts (StrategySpecs) must be exactly what the engine can build. */
class RuleSpecsAgreementTest {

    @Test
    void everyLeafTypeApiAcceptsIsBuildable() {
        RuleFactory factory = new RuleFactory();
        StrategySpecs.LEAF_PARAMS.forEach((type, params) -> {
            Map<String, Double> p = new HashMap<>();
            params.forEach(name -> p.put(name, name.equals("long") ? 20.0 : 5.0));
            assertThatCode(() -> factory.fromSpec(new RuleSpec(type, p, null))).as(type).doesNotThrowAnyException();
        });
        for (String group : StrategySpecs.GROUPS) {
            RuleSpec leaf = new RuleSpec("MOMENTUM_IMPROVES", Map.of("period", 3.0), null);
            assertThat(factory.fromSpec(new RuleSpec(group, null, List.of(leaf)))).isInstanceOf(CompositeCondition.class);
        }
    }

    @Test
    void everyStrategyNameApiAcceptsIsBuildable() {
        StrategyFactory f = new StrategyFactory(new RuleFactory());
        StrategySpecs.NAMES.stream().filter(n -> !n.equals(StrategySpecs.CUSTOM))
                .forEach(n -> assertThat(f.create(n, TradingIntent.SHORT_TERM, null)).as(n).isNotNull());
    }
}
