package edu.stocksim.shared.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

/**
 * Bar size of a session. Serialized as its short code ({@code "1m"}, {@code "1d"}, ...),
 * which is what the REST API and the messages use.
 */
public enum BarInterval {
    MIN_1("1m", Duration.ofMinutes(1)),
    MIN_5("5m", Duration.ofMinutes(5)),
    MIN_15("15m", Duration.ofMinutes(15)),
    HOUR_1("1h", Duration.ofHours(1)),
    DAY_1("1d", Duration.ofDays(1));

    private final String code;
    private final Duration duration;

    BarInterval(String code, Duration duration) {
        this.code = code;
        this.duration = duration;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public Duration duration() {
        return duration;
    }

    public boolean isIntraday() {
        return this != DAY_1;
    }

    /** Interval rules (architecture.md): which intervals suit which intent. */
    public static Set<BarInterval> allowedFor(TradingIntent intent) {
        return switch (intent) {
            case LONG_TERM -> EnumSet.of(DAY_1);
            case SHORT_TERM -> EnumSet.of(HOUR_1, DAY_1);
            case DAY_TRADING -> EnumSet.of(MIN_1, MIN_5, MIN_15, HOUR_1);
        };
    }

    public boolean suits(TradingIntent intent) {
        return allowedFor(intent).contains(this);
    }

    /** Accepts the short code ({@code "5m"}) or the enum name ({@code "MIN_5"}). */
    @JsonCreator
    public static BarInterval fromCode(String value) {
        for (BarInterval i : values()) {
            if (i.code.equalsIgnoreCase(value) || i.name().equalsIgnoreCase(value)) {
                return i;
            }
        }
        throw new IllegalArgumentException("Unknown bar interval: " + value);
    }
}
