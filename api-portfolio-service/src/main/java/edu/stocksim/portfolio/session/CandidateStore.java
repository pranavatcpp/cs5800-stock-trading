package edu.stocksim.portfolio.session;

import edu.stocksim.shared.domain.StockCandidate;
import edu.stocksim.shared.messages.CandidatesMessage;
import edu.stocksim.shared.messaging.RabbitTopology;
import org.springframework.amqp.rabbit.annotation.RabbitListener;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code screening.candidates} for the dashboard, in memory: the latest list for each session,
 * and every stock that was ever selected with its most recent selection. A historical replay
 * can end on a screening that selects nothing, so the latest list alone would hide the stocks
 * the simulation picked and traded.
 */
public class CandidateStore {

    /** A stock's most recent selection: its score and rank then, and whether it is still selected. */
    public record Selection(String ticker, double score, int rank, Instant asOf, boolean current) {
    }

    private final Map<String, List<StockCandidate>> latest = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Selection>> selected = new ConcurrentHashMap<>();

    @RabbitListener(queues = RabbitTopology.Q_PORTFOLIO_CANDIDATES)
    public void onMessage(CandidatesMessage msg) {
        onCandidates(msg.sessionId(), msg.asOf(), msg.candidates());
    }

    public void onCandidates(String sessionId, List<StockCandidate> list) {
        onCandidates(sessionId, null, list);
    }

    public void onCandidates(String sessionId, Instant asOf, List<StockCandidate> list) {
        List<StockCandidate> copy = List.copyOf(list);
        Map<String, Selection> picks = selected.computeIfAbsent(sessionId, k -> new LinkedHashMap<>());
        synchronized (picks) {
            latest.put(sessionId, copy);
            for (int i = 0; i < copy.size(); i++) {
                StockCandidate c = copy.get(i);
                picks.put(c.ticker(), new Selection(c.ticker(), c.score(), i + 1, asOf, true));
            }
            picks.replaceAll((ticker, s) -> s.current() && copy.stream().noneMatch(c -> c.ticker().equals(ticker))
                    ? new Selection(s.ticker(), s.score(), s.rank(), s.asOf(), false) : s);
        }
    }

    public List<StockCandidate> get(String sessionId) {
        return latest.getOrDefault(sessionId, List.of());
    }

    /** Every stock selected so far: still selected first (by rank), then by most recent selection. */
    public List<Selection> selections(String sessionId) {
        Map<String, Selection> picks = selected.get(sessionId);
        if (picks == null) {
            return List.of();
        }
        List<Selection> list;
        synchronized (picks) {
            list = new ArrayList<>(picks.values());
        }
        list.sort(Comparator.comparing(Selection::current).reversed()
                .thenComparing(Selection::asOf, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparingInt(Selection::rank));
        return list;
    }
}
