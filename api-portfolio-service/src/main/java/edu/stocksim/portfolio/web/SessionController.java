package edu.stocksim.portfolio.web;

import edu.stocksim.portfolio.domain.PortfolioRepository;
import edu.stocksim.portfolio.domain.SessionStatus;
import edu.stocksim.portfolio.domain.TradeRepository;
import edu.stocksim.portfolio.session.CandidateStore;
import edu.stocksim.portfolio.session.PerformanceTracker;
import edu.stocksim.portfolio.session.PortfolioView;
import edu.stocksim.portfolio.session.SessionNotFoundException;
import edu.stocksim.portfolio.session.SessionService;
import edu.stocksim.shared.domain.SessionConfig;
import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.domain.Trade;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** Our REST API for the dashboard. */
@RestController
@RequestMapping("/sessions")
public class SessionController {

    private final SessionService sessions;
    private final PortfolioRepository portfolios;
    private final CandidateStore candidates;
    private final PerformanceTracker performance;
    private final TradeRepository trades;

    public SessionController(SessionService sessions, PortfolioRepository portfolios, CandidateStore candidates,
                             PerformanceTracker performance, TradeRepository trades) {
        this.sessions = sessions;
        this.portfolios = portfolios;
        this.candidates = candidates;
        this.performance = performance;
        this.trades = trades;
    }

    /** {@code POST /sessions}: 201 with the session id; 400 if invalid; 503 if Market Data is down. */
    @PostMapping
    public ResponseEntity<Map<String, String>> createSession(@RequestBody SessionConfig req) {
        String id = sessions.start(req);
        return ResponseEntity.created(URI.create("/sessions/" + id)).body(Map.of("sessionId", id));
    }

    @GetMapping("/{id}")
    public SessionConfig getSession(@PathVariable("id") String id) {
        return portfolios.findSession(id).orElseThrow(() -> new SessionNotFoundException(id));
    }

    /** RUNNING, or FAILED with which service failed, why and when. */
    @GetMapping("/{id}/status")
    public SessionStatus getStatus(@PathVariable("id") String id) {
        return portfolios.findStatus(id).orElseThrow(() -> new SessionNotFoundException(id));
    }

    @GetMapping("/{id}/candidates")
    public List<StockCandidate> getCandidates(@PathVariable("id") String id) {
        getSession(id);
        return candidates.get(id);
    }

    /** Every stock screening selected during the session, with its most recent score and rank. */
    @GetMapping("/{id}/selections")
    public List<CandidateStore.Selection> getSelections(@PathVariable("id") String id) {
        getSession(id);
        return candidates.selections(id);
    }

    @GetMapping("/{id}/portfolio")
    public PortfolioView getPortfolio(@PathVariable("id") String id) {
        PortfolioView view = performance.report(id);
        if (view == null) {
            throw new SessionNotFoundException(id);
        }
        return view;
    }

    @GetMapping("/{id}/trades")
    public List<Trade> getTrades(@PathVariable("id") String id) {
        getSession(id);
        return trades.findBySession(id);
    }
}
