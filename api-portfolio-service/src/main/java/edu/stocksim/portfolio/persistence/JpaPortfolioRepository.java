package edu.stocksim.portfolio.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import edu.stocksim.portfolio.domain.Portfolio;
import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.Position;
import edu.stocksim.portfolio.domain.SessionStatus;
import edu.stocksim.shared.domain.BarInterval;
import edu.stocksim.shared.domain.Rules;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.TradingIntent;
import edu.stocksim.shared.domain.TradingMode;
import edu.stocksim.shared.messages.SessionFailedMessage;
import edu.stocksim.shared.messaging.Json;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** {@link PortfolioRepository} over JPA: tables sessions, portfolios, positions. */
@Repository
public class JpaPortfolioRepository implements PortfolioRepository {

    private final SessionJpa sessions;
    private final PortfolioJpa portfolios;

    JpaPortfolioRepository(SessionJpa sessions, PortfolioJpa portfolios) {
        this.sessions = sessions;
        this.portfolios = portfolios;
    }

    @Override
    public void create(SessionConfig c) {
        SessionEntity s = new SessionEntity();
        s.id = c.sessionId();
        s.mode = c.mode().name();
        s.intent = c.intent().name();
        s.barInterval = c.interval().code();
        s.tickers = String.join(",", c.tickers());
        s.strategy = c.strategyName();
        s.rulesJson = c.rules() == null ? null : toJson(c.rules());
        s.startingBalance = c.startingBalance();
        s.startDate = c.startDate();
        s.endDate = c.endDate();
        s.createdAt = Instant.now();
        sessions.save(s);

        PortfolioEntity p = new PortfolioEntity(c.sessionId());
        p.cash = c.startingBalance();
        p.realizedPnl = 0;
        portfolios.save(p);
    }

    @Override
    public Portfolio load(String sessionId) {
        return portfolios.findById(sessionId).map(e -> {
            Map<String, Position> positions = new LinkedHashMap<>();
            e.positions.forEach((t, v) -> positions.put(t, new Position(t, v.quantity, v.avgCost)));
            return new Portfolio(e.sessionId, e.cash, e.realizedPnl, positions);
        }).orElse(null);
    }

    @Override
    public void save(Portfolio p) {
        PortfolioEntity e = portfolios.findById(p.sessionId())
                .orElseThrow(() -> new IllegalStateException("no portfolio for session " + p.sessionId()));
        e.cash = p.cash();
        e.realizedPnl = p.realizedPnl();
        e.positions.keySet().retainAll(p.positions().keySet());
        p.positions().forEach((t, pos) -> e.positions.put(t, new PortfolioEntity.PositionValue(pos.quantity(), pos.avgCost())));
        portfolios.save(e);
    }

    @Override
    public Optional<SessionConfig> findSession(String sessionId) {
        return sessions.findById(sessionId).map(s -> new SessionConfig(s.id, TradingMode.valueOf(s.mode),
                TradingIntent.valueOf(s.intent), BarInterval.fromCode(s.barInterval),
                Arrays.asList(s.tickers.split(",")), s.startDate, s.endDate, s.startingBalance, s.strategy,
                s.rulesJson == null ? null : Json.read(s.rulesJson.getBytes(), Rules.class)));
    }

    /** Its own transaction (or the caller's), since the conditional update needs one. */
    @Override
    @Transactional
    public boolean markFailed(SessionFailedMessage f) {
        return sessions.markFailed(f.sessionId(), f.service(), f.reason(), f.failedAt()) == 1;
    }

    @Override
    public Optional<SessionStatus> findStatus(String sessionId) {
        return sessions.findById(sessionId).map(s -> new SessionStatus(s.id, SessionStatus.State.valueOf(s.status),
                s.failedBy, s.error, s.failedAt));
    }

    private static String toJson(Rules rules) {
        try {
            return Json.mapper().writeValueAsString(rules);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("cannot store rules", e);
        }
    }
}
