package edu.stocksim.portfolio.domain;

import edu.stocksim.portfolio.order.BuyOrder;
import edu.stocksim.portfolio.order.SellOrder;
import edu.stocksim.shared.domain.Trade;
import edu.stocksim.shared.domain.TradeStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** COMMAND: buy and sell change cash and positions; impossible orders are REJECTED. */
class PortfolioCommandTest {

    static final Instant T = Instant.parse("2024-01-02T00:00:00Z");

    static BuyOrder buy(String id, String ticker, int qty, double price) {
        return new BuyOrder(id, "s1", ticker, qty, price, T);
    }

    static SellOrder sell(String id, String ticker, int qty, double price) {
        return new SellOrder(id, "s1", ticker, qty, price, T);
    }

    @Test
    void buyReducesCashAndOpensAPosition() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        Trade t = buy("o1", "AAPL", 10, 150).execute(p);

        assertThat(t.status()).isEqualTo(TradeStatus.FILLED);
        assertThat(t.cashAfter()).isEqualTo(8_500);
        assertThat(p.cash()).isEqualTo(8_500);
        assertThat(p.positions().get("AAPL")).isEqualTo(new Position("AAPL", 10, 150));
    }

    @Test
    void buyingMoreAveragesTheCost() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 10, 100).execute(p);
        buy("o2", "AAPL", 10, 200).execute(p);
        assertThat(p.positions().get("AAPL").avgCost()).isEqualTo(150);
        assertThat(p.positions().get("AAPL").quantity()).isEqualTo(20);
    }

    @Test
    void aBuyBeyondCashIsRejectedAndChangesNothing() {
        Portfolio p = Portfolio.opening("s1", 1_000);
        Trade t = buy("o1", "AAPL", 10, 150).execute(p);

        assertThat(t.status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(t.cashAfter()).isEqualTo(1_000);
        assertThat(p.cash()).isEqualTo(1_000);
        assertThat(p.positions()).isEmpty();
    }

    @Test
    void spendingExactlyAllCashIsAllowed() {
        Portfolio p = Portfolio.opening("s1", 1_500);
        assertThat(buy("o1", "AAPL", 10, 150).execute(p).status()).isEqualTo(TradeStatus.FILLED);
        assertThat(p.cash()).isZero();
    }

    @Test
    void aBuyOneCentBeyondCashIsRejected() {
        Portfolio p = Portfolio.opening("s1", 1_499.99);
        assertThat(buy("o1", "AAPL", 10, 150).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(p.cash()).isEqualTo(1_499.99);
        assertThat(p.positions()).isEmpty();
    }

    @Test
    void sellAddsCashAndRealizesProfit() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 10, 100).execute(p);
        Trade t = sell("o2", "AAPL", 4, 130).execute(p);

        assertThat(t.status()).isEqualTo(TradeStatus.FILLED);
        assertThat(p.cash()).isEqualTo(9_000 + 520);
        assertThat(p.realizedPnl()).isCloseTo(120, within(1e-9));
        assertThat(p.positions().get("AAPL").quantity()).isEqualTo(6);
        assertThat(p.positions().get("AAPL").avgCost()).isEqualTo(100);
    }

    @Test
    void sellingEverythingClosesThePosition() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 10, 100).execute(p);
        sell("o2", "AAPL", 10, 90).execute(p);
        assertThat(p.positions()).isEmpty();
        assertThat(p.realizedPnl()).isEqualTo(-100);
        assertThat(p.cash()).isEqualTo(9_900);
    }

    @Test
    void aSellBeyondOwnedSharesIsRejected() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 5, 100).execute(p);

        assertThat(sell("o2", "AAPL", 6, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(sell("o3", "MSFT", 1, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(p.positions().get("AAPL").quantity()).isEqualTo(5);
        assertThat(p.cash()).isEqualTo(9_500);
    }

    @Test
    void zeroOrNegativeQuantitiesAreRejected() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        assertThat(buy("o1", "AAPL", 0, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(buy("o2", "AAPL", -5, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(p.cash()).isEqualTo(10_000);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, -1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void invalidPricesAreRejectedForBuysAndSells(double badPrice) {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 10, 100).execute(p);

        assertThat(buy("o2", "AAPL", 1, badPrice).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(sell("o3", "AAPL", 10, badPrice).execute(p).status()).isEqualTo(TradeStatus.REJECTED);

        assertThat(p.cash()).isEqualTo(9_000);
        assertThat(p.realizedPnl()).isZero();
        assertThat(p.positions().get("AAPL")).isEqualTo(new Position("AAPL", 10, 100));
    }

    @Test
    void zeroOrNegativeSellQuantitiesAreRejected() {
        Portfolio p = Portfolio.opening("s1", 10_000);
        buy("o1", "AAPL", 10, 100).execute(p);
        assertThat(sell("o2", "AAPL", 0, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(sell("o3", "AAPL", -3, 100).execute(p).status()).isEqualTo(TradeStatus.REJECTED);
        assertThat(p.positions().get("AAPL").quantity()).isEqualTo(10);
        assertThat(p.cash()).isEqualTo(9_000);
    }

    @Test
    void theReceiverRefusesDirectImpossibleChanges() {
        Portfolio p = Portfolio.opening("s1", 100);
        assertThatThrownBy(() -> p.buy("AAPL", 10, 100)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> p.sell("AAPL", 1, 100)).isInstanceOf(IllegalStateException.class);
    }
}
