package edu.stocksim.shared.domain;

/** Answer of {@code GET /capabilities/check}: can the API serve this interval and range? */
public record SupportCheck(boolean supported, String reason) {

    public static SupportCheck ok() {
        return new SupportCheck(true, null);
    }

    public static SupportCheck no(String reason) {
        return new SupportCheck(false, reason);
    }
}
