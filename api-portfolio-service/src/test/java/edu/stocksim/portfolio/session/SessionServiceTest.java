package edu.stocksim.portfolio.session;

import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.portfolio.marketdata.MarketDataUnavailableException;
import edu.stocksim.portfolio.testing.InMemoryPortfolioRepository;
import edu.stocksim.portfolio.testing.RecordingPublisher;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.RuleSpec;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.portfolio.domain.SessionStatus;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SessionServiceTest {

    static final Instant START = Instant.parse("2024-01-01T00:00:00Z");
    static final Instant END = Instant.parse("2024-06-01T00:00:00Z");

    final InMemoryPortfolioRepository portfolios = new InMemoryPortfolioRepository();
    final RecordingPublisher publisher = new RecordingPublisher();
    SupportCheck apiAnswer = SupportCheck.ok();
    final List<BarInterval> checked = new java.util.ArrayList<>();

    final MarketDataClient marketData = new MarketDataClient(null) {
        @Override
        public SupportCheck check(BarInterval interval, Instant from, Instant to, TradingMode mode) {
            checked.add(interval);
            if (apiAnswer == null) {
                throw new MarketDataUnavailableException("down", null);
            }
            return apiAnswer;
        }
    };

    final SessionFailures failures = new SessionFailures(portfolios, TransactionOperations.withoutTransaction());
    final SessionFailureReporter reporter = new SessionFailureReporter(publisher, "api-portfolio-service",
            java.time.Clock.systemUTC(), failures::record);
    final SessionService service = new SessionService(portfolios, marketData, publisher,
            TransactionOperations.withoutTransaction(), reporter);

    static SessionConfig request(TradingIntent intent, BarInterval interval) {
        return new SessionConfig(null, TradingMode.HISTORICAL, intent, interval, List.of("aapl", " msft ", "AAPL"),
                START, END, 25_000, "Momentum", null);
    }

    @Test
    void startsASessionSavesItsPortfolioAndPublishesSessionStarted() {
        String id = service.start(request(TradingIntent.SHORT_TERM, BarInterval.DAY_1));

        SessionConfig saved = portfolios.findSession(id).orElseThrow();
        assertThat(saved.tickers()).containsExactly("AAPL", "MSFT");
        assertThat(saved.strategyName()).isEqualTo("momentum");
        assertThat(portfolios.load(id).cash()).isEqualTo(25_000);
        assertThat(publisher.messages(RabbitTopology.SESSION_STARTED)).containsExactly(saved);
    }

    @Test
    void aSessionThatCannotBeStartedIsMarkedFailedInsteadOfLeftRunning() {
        publisher.failOn.add(RabbitTopology.SESSION_STARTED);

        assertThatThrownBy(() -> service.start(request(TradingIntent.SHORT_TERM, BarInterval.DAY_1)))
                .isInstanceOf(SessionStartFailedException.class)
                .hasMessageContaining("session.started was not sent")
                .hasMessageContaining("Connection refused");

        SessionStatus status = portfolios.findStatus(
                ((SessionFailedMessage) publisher.messages(RabbitTopology.SESSION_FAILED).get(0)).sessionId()).orElseThrow();
        assertThat(status.status()).isEqualTo(SessionStatus.State.FAILED);
        assertThat(status.failedBy()).isEqualTo("api-portfolio-service");
        assertThat(status.error()).contains("Connection refused");
    }

    @Test
    void aFailureReportedByAnyServiceIsRecordedOnceWithTheFirstReason() {
        String id = service.start(request(TradingIntent.SHORT_TERM, BarInterval.DAY_1));
        assertThat(portfolios.findStatus(id).orElseThrow().status()).isEqualTo(SessionStatus.State.RUNNING);

        failures.onSessionFailed(new SessionFailedMessage(id, "trading-service", "strategy threw", START));
        failures.onSessionFailed(new SessionFailedMessage(id, "market-data-service", "stopped", END));

        SessionStatus status = portfolios.findStatus(id).orElseThrow();
        assertThat(status.status()).isEqualTo(SessionStatus.State.FAILED);
        assertThat(status.failedBy()).isEqualTo("trading-service");
        assertThat(status.error()).isEqualTo("strategy threw");
        assertThat(status.failedAt()).isEqualTo(START);
    }

    @Test
    void dayTradingWithDailyBarsIsRejectedBeforeAskingTheApi() {
        assertThatThrownBy(() -> service.start(request(TradingIntent.DAY_TRADING, BarInterval.DAY_1)))
                .isInstanceOf(InvalidSessionException.class)
                .hasMessageContaining("1d does not suit DAY_TRADING");
        assertThat(checked).isEmpty();
        assertThat(publisher.published).isEmpty();
    }

    @Test
    void anIntervalTheApiCannotProvideIsRejectedWithItsReason() {
        apiAnswer = SupportCheck.no("the API has 1m history only back to 2025-01-01");
        assertThatThrownBy(() -> service.start(request(TradingIntent.DAY_TRADING, BarInterval.MIN_1)))
                .isInstanceOf(InvalidSessionException.class)
                .hasMessageContaining("1m history only back to");
        assertThat(publisher.published).isEmpty();
    }

    @Test
    void marketDataBeingDownIsNotABadRequest() {
        apiAnswer = null;
        assertThatThrownBy(() -> service.start(request(TradingIntent.LONG_TERM, BarInterval.DAY_1)))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void rejectsInvalidRequests() {
        SessionConfig ok = request(TradingIntent.LONG_TERM, BarInterval.DAY_1);
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), ok.startDate(),
                ok.endDate(), 0, null, null), "balance");
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), List.of(), ok.startDate(),
                ok.endDate(), 100, null, null), "at least one ticker");
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), List.of("bad ticker!"),
                ok.startDate(), ok.endDate(), 100, null, null), "invalid ticker");
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), null, null,
                100, null, null), "needs start_date and end_date");
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), END, START,
                100, null, null), "before end_date");
        assertInvalid(new SessionConfig(null, null, ok.intent(), ok.interval(), ok.tickers(), START, END,
                100, null, null), "mode is required");
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), START, END,
                100, "yolo", null), "unknown strategy");
    }

    @Test
    void customRulesAreCheckedUpFront() {
        SessionConfig ok = request(TradingIntent.SHORT_TERM, BarInterval.DAY_1);
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), START, END,
                100, "custom", null), "rules.buy and rules.sell");
        Rules badSell = new Rules(new RuleSpec("PRICE_DROP", Map.of("pct", 2.0), null),
                new RuleSpec("AND", null, List.of(new RuleSpec("SMA_CROSS_BELOW", Map.of("short", 5.0), null))));
        assertInvalid(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(), START, END,
                100, "custom", badSell), "rules.sell.AND[0]: SMA_CROSS_BELOW needs param 'long'");

        Rules good = new Rules(new RuleSpec("PRICE_DROP", Map.of("pct", 2.0), null),
                new RuleSpec("MOMENTUM_BELOW", Map.of("period", 5.0), null));
        String id = service.start(new SessionConfig(null, ok.mode(), ok.intent(), ok.interval(), ok.tickers(),
                START, END, 100, "custom", good));
        assertThat(portfolios.findSession(id).orElseThrow().rules()).isEqualTo(good);
    }

    @Test
    void emptyRuleTreesAndFractionalPeriodsAre400BeforeTheSessionStarts() {
        SessionConfig ok = request(TradingIntent.SHORT_TERM, BarInterval.DAY_1);
        RuleSpec sell = new RuleSpec("MOMENTUM_BELOW", Map.of("period", 5.0), null);
        java.util.function.Function<RuleSpec, SessionConfig> withBuy = buy -> new SessionConfig(null, ok.mode(),
                ok.intent(), ok.interval(), ok.tickers(), START, END, 100, "custom", new Rules(buy, sell));

        assertInvalid(withBuy.apply(new RuleSpec("OR", null, List.of())), "OR needs at least one child");
        assertInvalid(withBuy.apply(new RuleSpec("MOMENTUM_IMPROVES", Map.of("period", 2.5), null)),
                "rules.buy: MOMENTUM_IMPROVES param 'period' must be a whole number >= 1");
        assertInvalid(withBuy.apply(new RuleSpec("AND", null, List.of(
                        new RuleSpec("SMA_CROSS_ABOVE", Map.of("short", 5.0, "long", 20.5), null)))),
                "rules.buy.AND[0]: SMA_CROSS_ABOVE param 'long' must be a whole number >= 1");
        assertInvalid(withBuy.apply(new RuleSpec("SMA_CROSS_ABOVE", Map.of("short", 20.0, "long", 5.0), null)),
                "short must be less than long");
        assertInvalid(withBuy.apply(new RuleSpec("PRICE_DROP", Map.of("pct", -1.0), null)),
                "param 'pct' must be >= 0");
        assertThat(publisher.published).isEmpty();
    }

    @Test
    void liveSessionsDoNotNeedDates() {
        String id = service.start(new SessionConfig(null, TradingMode.LIVE, TradingIntent.DAY_TRADING,
                BarInterval.MIN_5, List.of("AAPL"), null, null, 1_000, null, null));
        assertThat(portfolios.findSession(id).orElseThrow().strategyName()).isEqualTo("ma-crossover");
    }

    private void assertInvalid(SessionConfig request, String message) {
        assertThatThrownBy(() -> service.start(request)).isInstanceOf(InvalidSessionException.class)
                .hasMessageContaining(message);
    }
}
