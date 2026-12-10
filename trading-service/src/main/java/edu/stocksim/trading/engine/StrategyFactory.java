package edu.stocksim.trading.engine;

import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.trading.rules.RuleFactory;

import java.util.Locale;

/**
 * Picks the strategy named in the session. Built-in strategies take their periods from the
 * intent (longer for long-term investing, shorter for day trading); {@code custom} builds
 * the user's rule trees.
 * <pre>
 * name                         LONG_TERM   SHORT_TERM   DAY_TRADING
 * ma-crossover (short/long)    20 / 50     10 / 30      5 / 20
 * momentum (lookback)          20          10           5
 * custom                       rules.buy + rules.sell (both required)
 * </pre>
 */
public class StrategyFactory {

    public static final String MA_CROSSOVER = "ma-crossover";
    public static final String MOMENTUM = "momentum";
    public static final String CUSTOM = "custom";

    private final RuleFactory ruleFactory;

    public StrategyFactory(RuleFactory ruleFactory) {
        this.ruleFactory = ruleFactory;
    }

    public TradingStrategy create(String strategyName, TradingIntent intent, Rules rules) {
        String name = strategyName == null ? MA_CROSSOVER : strategyName.toLowerCase(Locale.ROOT);
        return switch (name) {
            case MA_CROSSOVER, "moving-average-crossover" -> switch (intent) {
                case LONG_TERM -> new MovingAverageCrossoverStrategy(20, 50);
                case SHORT_TERM -> new MovingAverageCrossoverStrategy(10, 30);
                case DAY_TRADING -> new MovingAverageCrossoverStrategy(5, 20);
            };
            case MOMENTUM -> switch (intent) {
                case LONG_TERM -> new MomentumStrategy(20);
                case SHORT_TERM -> new MomentumStrategy(10);
                case DAY_TRADING -> new MomentumStrategy(5);
            };
            case CUSTOM -> {
                if (rules == null || rules.buy() == null || rules.sell() == null) {
                    throw new IllegalArgumentException("custom strategy needs rules.buy and rules.sell");
                }
                yield new CustomRuleStrategy(ruleFactory.fromSpec(rules.buy()), ruleFactory.fromSpec(rules.sell()));
            }
            default -> throw new IllegalArgumentException("unknown strategy: " + strategyName
                    + " (use " + MA_CROSSOVER + ", " + MOMENTUM + " or " + CUSTOM + ")");
        };
    }
}
