package edu.stocksim.portfolio.persistence;

import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.Position;
import edu.stocksim.portfolio.domain.SessionStatus;
import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.OrderSide;
import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.SessionFailedMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The JPA adapters against a real schema (Flyway migration + Hibernate validate). */
abstract class RepositoryContract {

    static final Instant T1 = Instant.parse("2024-01-02T00:00:00Z");
    static final Instant T2 = Instant.parse("2024-01-03T00:00:00Z");

    @Autowired
    PortfolioRepository portfolios;

    @Autowired
    TradeRepository trades;

    static SessionConfig session(String id) {
        Rules rules = new Rules(new RuleSpec("PRICE_DROP", Map.of("pct", 2.0), null),
                new RuleSpec("OR", null, List.of(new RuleSpec("MOMENTUM_BELOW", Map.of("period", 5.0), null))));
        return new SessionConfig(id, TradingMode.HISTORICAL, TradingIntent.DAY_TRADING, BarInterval.MIN_5,
                List.of("AAPL", "MSFT"), T1, T2, 10_000, "custom", rules);
    }

    static Trade trade(String session, String orderId, Instant time, TradeStatus status) {
        return new Trade("t-" + orderId, orderId, session, OrderSide.BUY, "AAPL", 3, 101.5, time, status, 9_695.5);
    }

    @Test
    void sessionsRoundTrip() {
        portfolios.create(session("s1"));
        assertThat(portfolios.findSession("s1")).contains(session("s1"));
        assertThat(portfolios.findSession("nope")).isEmpty();
    }

    @Test
    void aNewPortfolioStartsWithTheBalance() {
        portfolios.create(session("s1"));
        Portfolio p = portfolios.load("s1");
        assertThat(p.cash()).isEqualTo(10_000);
        assertThat(p.realizedPnl()).isZero();
        assertThat(p.positions()).isEmpty();
        assertThat(portfolios.load("nope")).isNull();
    }

    @Test
    void positionsAreSavedUpdatedAndRemoved() {
        portfolios.create(session("s1"));
        Portfolio p = portfolios.load("s1");
        p.buy("AAPL", 10, 100);
        p.buy("MSFT", 2, 300);
        portfolios.save(p);

        Portfolio loaded = portfolios.load("s1");
        assertThat(loaded.positions()).containsOnly(
                Map.entry("AAPL", new Position("AAPL", 10, 100)), Map.entry("MSFT", new Position("MSFT", 2, 300)));

        loaded.sell("MSFT", 2, 310);
        loaded.sell("AAPL", 4, 90);
        portfolios.save(loaded);

        Portfolio after = portfolios.load("s1");
        assertThat(after.positions()).containsOnlyKeys("AAPL");
        assertThat(after.positions().get("AAPL").quantity()).isEqualTo(6);
        assertThat(after.realizedPnl()).isEqualTo(20 - 40);
        assertThat(after.cash()).isEqualTo(10_000 - 1_000 - 600 + 620 + 360);
    }

    @Test
    void tradesRoundTripInSimTimeOrder() {
        portfolios.create(session("s1"));
        trades.save(trade("s1", "o2", T2, TradeStatus.REJECTED));
        trades.save(trade("s1", "o1", T1, TradeStatus.FILLED));

        assertThat(trades.findByOrderId("o1")).isEqualTo(trade("s1", "o1", T1, TradeStatus.FILLED));
        assertThat(trades.findByOrderId("nope")).isNull();
        assertThat(trades.findBySession("s1")).extracting(Trade::orderId).containsExactly("o1", "o2");
    }

    @Test
    void aSessionRunsUntilItsFirstFailureWhichIsKept() {
        portfolios.create(session("s1"));
        assertThat(portfolios.findStatus("s1")).contains(SessionStatus.running("s1"));

        assertThat(portfolios.markFailed(new SessionFailedMessage("s1", "trading-service", "bad bar", T1))).isTrue();
        assertThat(portfolios.markFailed(new SessionFailedMessage("s1", "market-data-service", "later", T2))).isFalse();

        assertThat(portfolios.findStatus("s1")).contains(
                new SessionStatus("s1", SessionStatus.State.FAILED, "trading-service", "bad bar", T1));
        assertThat(portfolios.markFailed(new SessionFailedMessage("nope", "x", "y", T1))).isFalse();
        assertThat(portfolios.findStatus("nope")).isEmpty();
    }

    @Test
    void anOrderIdCanBeStoredOnlyOnce() {
        portfolios.create(session("s1"));
        trades.save(trade("s1", "o1", T1, TradeStatus.FILLED));
        Trade dup = new Trade("another-id", "o1", "s1", OrderSide.BUY, "AAPL", 3, 101.5, T1, TradeStatus.FILLED, 1);
        assertThatThrownBy(() -> trades.save(dup)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
