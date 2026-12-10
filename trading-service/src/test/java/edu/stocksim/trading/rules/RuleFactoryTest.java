package edu.stocksim.trading.rules;

import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.messaging.Json;
import edu.stocksim.trading.Bars;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuleFactoryTest {

    private final RuleFactory factory = new RuleFactory();

    private static RuleSpec spec(String json) throws Exception {
        return Json.mapper().readValue(json, RuleSpec.class);
    }

    @Test
    void buildsTheTreeFromJson() throws Exception {
        TradingCondition rule = factory.fromSpec(spec("""
                {"type":"AND","children":[
                  {"type":"PRICE_DROP","params":{"pct":2}},
                  {"type":"or","children":[
                    {"type":"VOLUME_INCREASE","params":{"pct":50,"period":3}},
                    {"type":"MOMENTUM_IMPROVES","params":{"period":2}}]}]}"""));

        assertThat(rule).hasToString(
                "AND(PriceDrop(2.0%, 1), OR(VolumeIncrease(50.0%, 3), MomentumImproves(2)))");
        assertThat(rule.evaluate(Bars.ctx(Bars.closes("A", 100, 90, 95, 92)))).isTrue();
        assertThat(rule.evaluate(Bars.ctx(Bars.closes("A", 100, 101, 102, 103, 100.5)))).isFalse();
    }

    @Test
    void buildsEveryLeafType() throws Exception {
        assertThat(factory.fromSpec(spec("{\"type\":\"SMA_CROSS_ABOVE\",\"params\":{\"short\":5,\"long\":20}}")))
                .hasToString("SmaCrossAbove(5, 20)");
        assertThat(factory.fromSpec(spec("{\"type\":\"SMA_CROSS_BELOW\",\"params\":{\"short\":5,\"long\":20}}")))
                .hasToString("SmaCrossBelow(5, 20)");
        assertThat(factory.fromSpec(spec("{\"type\":\"MOMENTUM_BELOW\",\"params\":{\"period\":10}}")))
                .hasToString("MomentumBelow(10, 0.0)");
        assertThat(factory.fromSpec(spec("{\"type\":\"MOMENTUM_ABOVE\",\"params\":{\"period\":10,\"threshold\":0.01}}")))
                .hasToString("MomentumAbove(10, 0.01)");
    }

    @Test
    void rejectsEmptyGroupsAndMissingChildren() throws Exception {
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"OR\"}")))
                .hasMessageContaining("at least one child");
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"AND\",\"children\":[{\"type\":\"OR\",\"children\":[]}]}")))
                .hasMessageContaining("at least one child");
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"\"}"))).hasMessageContaining("required");
    }

    @Test
    void rejectsFractionalOrNonPositivePeriods() throws Exception {
        for (String bad : java.util.List.of(
                "{\"type\":\"MOMENTUM_IMPROVES\",\"params\":{\"period\":2.5}}",
                "{\"type\":\"MOMENTUM_BELOW\",\"params\":{\"period\":0}}",
                "{\"type\":\"PRICE_DROP\",\"params\":{\"pct\":2,\"lookback\":1.5}}",
                "{\"type\":\"VOLUME_INCREASE\",\"params\":{\"pct\":20,\"period\":-3}}",
                "{\"type\":\"SMA_CROSS_ABOVE\",\"params\":{\"short\":5.5,\"long\":20}}")) {
            assertThatThrownBy(() -> factory.fromSpec(spec(bad))).as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("whole number >= 1");
        }
    }

    @Test
    void rejectsNegativePercentages() throws Exception {
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"PRICE_DROP\",\"params\":{\"pct\":-2}}")))
                .hasMessageContaining("pct");
    }

    @Test
    void rejectsInvalidSpecsWithAReadableMessage() throws Exception {
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"NOPE\"}")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unknown rule type");
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"PRICE_DROP\"}")))
                .hasMessageContaining("needs param 'pct'");
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"AND\",\"children\":[]}")))
                .hasMessageContaining("at least one child");
        assertThatThrownBy(() -> factory.fromSpec(spec("{\"type\":\"SMA_CROSS_ABOVE\",\"params\":{\"short\":20,\"long\":5}}")))
                .hasMessageContaining("short must be less than long");
        assertThatThrownBy(() -> factory.fromSpec(null)).hasMessageContaining("required");
    }
}
