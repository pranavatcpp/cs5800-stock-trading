package edu.stocksim.portfolio.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

interface SessionJpa extends JpaRepository<SessionEntity, String> {

    /** Atomically RUNNING → FAILED; returns 0 if the session is unknown or already failed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update SessionEntity s set s.status = 'FAILED', s.failedBy = :failedBy, s.error = :error,"
            + " s.failedAt = :failedAt where s.id = :id and s.status = 'RUNNING'")
    int markFailed(@Param("id") String id, @Param("failedBy") String failedBy, @Param("error") String error,
                   @Param("failedAt") Instant failedAt);
}
