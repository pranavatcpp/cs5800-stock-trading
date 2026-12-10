package edu.stocksim.shared.messages;

import edu.stocksim.shared.domain.StockCandidate;

import java.time.Instant;
import java.util.List;

/** {@code screening.candidates}: ranked candidates for a session, as of a bar time. */
public record CandidatesMessage(String sessionId, Instant asOf, List<StockCandidate> candidates) {

    public CandidatesMessage {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }
}
