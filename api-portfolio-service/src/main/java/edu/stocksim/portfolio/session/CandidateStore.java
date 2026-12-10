package edu.stocksim.portfolio.session;

import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The latest {@code screening.candidates} for each session, for the dashboard. In memory. */
public class CandidateStore {

    private final Map<String, List<StockCandidate>> latest = new ConcurrentHashMap<>();

    @RabbitListener(queues = RabbitTopology.Q_PORTFOLIO_CANDIDATES)
    public void onMessage(CandidatesMessage msg) {
        onCandidates(msg.sessionId(), msg.candidates());
    }

    public void onCandidates(String sessionId, List<StockCandidate> list) {
        latest.put(sessionId, List.copyOf(list));
    }

    public List<StockCandidate> get(String sessionId) {
        return latest.getOrDefault(sessionId, List.of());
    }
}
