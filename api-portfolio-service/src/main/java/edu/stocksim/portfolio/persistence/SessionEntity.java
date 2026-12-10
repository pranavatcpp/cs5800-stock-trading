package edu.stocksim.portfolio.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "sessions")
public class SessionEntity {

    @Id
    @Column(name = "id", length = 64)
    String id;

    @Column(name = "mode", nullable = false, length = 16)
    String mode;

    @Column(name = "intent", nullable = false, length = 16)
    String intent;

    @Column(name = "bar_interval", nullable = false, length = 16)
    String barInterval;

    /** Comma-separated. */
    @Column(name = "tickers", nullable = false, length = 1000)
    String tickers;

    @Column(name = "strategy", nullable = false, length = 64)
    String strategy;

    @Column(name = "rules_json", length = 10000)
    String rulesJson;

    @Column(name = "starting_balance", nullable = false)
    double startingBalance;

    @Column(name = "start_date")
    Instant startDate;

    @Column(name = "end_date")
    Instant endDate;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    /** RUNNING or FAILED. */
    @Column(name = "status", nullable = false, length = 16)
    String status = "RUNNING";

    @Column(name = "failed_by", length = 64)
    String failedBy;

    @Column(name = "error", length = 1000)
    String error;

    @Column(name = "failed_at")
    Instant failedAt;

    protected SessionEntity() {
    }
}
