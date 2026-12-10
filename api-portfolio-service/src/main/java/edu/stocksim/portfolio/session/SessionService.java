package edu.stocksim.portfolio.session;

import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.marketdata.MarketDataClient;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.StrategySpecs;
import edu.stocksim.shared.domain.SupportCheck;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.failure.SessionFailureReporter;
import edu.stocksim.shared.messaging.MessagePublisher;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.springframework.transaction.support.TransactionOperations;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Starts a session: validate the request, check the interval suits the intent and that the
 * API supports it, save the session and a portfolio with the starting balance (one
 * transaction), then publish {@code session.started}. If that publish fails, the saved
 * session is marked FAILED (not left "running" with nothing happening) and the caller gets 503.
 */
public class SessionService {

    static final int MAX_TICKERS = 20;
    static final double MAX_BALANCE = 1e9;
    private static final Pattern TICKER = Pattern.compile("[A-Z][A-Z0-9.\\-]{0,9}");

    private final PortfolioRepository portfolios;
    private final MarketDataClient marketData;
    private final MessagePublisher publisher;
    private final TransactionOperations tx;
    private final SessionFailureReporter failures;

    public SessionService(PortfolioRepository portfolios, MarketDataClient marketData,
                          MessagePublisher publisher, TransactionOperations tx, SessionFailureReporter failures) {
        this.portfolios = portfolios;
        this.marketData = marketData;
        this.publisher = publisher;
        this.tx = tx;
        this.failures = failures;
    }

    /** @return the new session id. Throws {@link InvalidSessionException} for a bad request. */
    public String start(SessionConfig request) {
        SessionConfig config = normalize(request);
        validateInterval(config);
        SessionConfig saved = config.withSessionId(UUID.randomUUID().toString());
        tx.executeWithoutResult(status -> portfolios.create(saved));
        try {
            publisher.publish(RabbitTopology.SESSION_STARTED, saved);
        } catch (RuntimeException e) {
            String reason = SessionFailureReporter.describe("could not start the simulation (session.started was not sent)", e);
            failures.report(saved.sessionId(), reason, e);
            throw new SessionStartFailedException(reason, e);
        }
        return saved.sessionId();
    }

    /** The interval must suit the intent (day trading = intraday only) AND the API must support it. */
    void validateInterval(SessionConfig config) {
        BarInterval interval = config.interval();
        if (!interval.suits(config.intent())) {
            throw new InvalidSessionException("interval " + interval.code() + " does not suit " + config.intent()
                    + " (allowed: " + BarInterval.allowedFor(config.intent()).stream().map(BarInterval::code).toList() + ")");
        }
        SupportCheck check = marketData.check(interval, config.startDate(), config.endDate(), config.mode());
        if (!check.supported()) {
            throw new InvalidSessionException("market data API cannot provide this: " + check.reason());
        }
    }

    SessionConfig normalize(SessionConfig r) {
        if (r == null) {
            throw new InvalidSessionException("request body is required");
        }
        require(r.mode() != null, "mode is required (HISTORICAL or LIVE)");
        require(r.intent() != null, "intent is required (LONG_TERM, SHORT_TERM or DAY_TRADING)");
        require(r.interval() != null, "interval is required (1m, 5m, 15m, 1h or 1d)");
        require(r.startingBalance() > 0 && r.startingBalance() <= MAX_BALANCE,
                "balance must be > 0 and at most " + (long) MAX_BALANCE);
        Set<String> tickers = new LinkedHashSet<>();
        for (String t : r.tickers()) {
            String ticker = t == null ? "" : t.trim().toUpperCase(Locale.ROOT);
            require(TICKER.matcher(ticker).matches(), "invalid ticker '" + t + "'");
            tickers.add(ticker);
        }
        require(!tickers.isEmpty(), "at least one ticker is required");
        require(tickers.size() <= MAX_TICKERS, "at most " + MAX_TICKERS + " tickers");
        if (r.mode() == TradingMode.HISTORICAL) {
            require(r.startDate() != null && r.endDate() != null, "historical mode needs start_date and end_date");
        }
        if (r.startDate() != null && r.endDate() != null) {
            require(r.startDate().isBefore(r.endDate()), "start_date must be before end_date");
        }
        String strategy;
        try {
            strategy = StrategySpecs.validate(r.strategyName(), r.rules());
        } catch (IllegalArgumentException e) {
            throw new InvalidSessionException(e.getMessage());
        }
        return new SessionConfig(null, r.mode(), r.intent(), r.interval(), List.copyOf(tickers),
                r.startDate(), r.endDate(), r.startingBalance(), strategy, r.rules());
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new InvalidSessionException(message);
        }
    }
}
