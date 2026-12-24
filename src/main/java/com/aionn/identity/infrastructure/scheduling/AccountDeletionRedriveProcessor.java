package com.aionn.identity.infrastructure.scheduling;

import com.aionn.identity.application.port.out.integration.IdentityIntegrationEventPublisherPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Re-publishes {@code AccountDeletedIntegrationEvent} with a fresh event id for accounts that were
 * deleted within the retention window. Downstream listeners are idempotent, so this catches rows
 * written in flight after the first erasure pass (eventual fencing) without those services having
 * to store their own tombstone tables.
 *
 * <p>Sweep cadence ages out: every 10 minutes during the first hour, hourly up to 24 hours, then
 * every 6 hours until the 7-day retention cutoff.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionRedriveProcessor {

    static final Duration RETENTION = Duration.ofDays(7);
    static final Duration FAST_WINDOW = Duration.ofHours(1);
    static final Duration MEDIUM_WINDOW = Duration.ofHours(24);
    static final Duration FAST_INTERVAL = Duration.ofMinutes(10);
    static final Duration MEDIUM_INTERVAL = Duration.ofHours(1);
    static final Duration SLOW_INTERVAL = Duration.ofHours(6);
    static final int BATCH_SIZE = 50;

    private static final String CANDIDATES_SQL = """
            SELECT r.user_id, r.completed_at, r.last_redrive_at
            FROM account_deletion_requests r
            WHERE r.status = 'COMPLETED'
              AND r.completed_at IS NOT NULL
              AND r.completed_at > ?
            ORDER BY r.last_redrive_at NULLS FIRST, r.completed_at, r.deletion_request_id
            """;

    private static final String MARK_REDRIVEN_SQL = """
            UPDATE account_deletion_requests
            SET last_redrive_at = ?, redrive_count = redrive_count + 1
            WHERE user_id = ? AND status = 'COMPLETED'
            """;

    private final JdbcTemplate jdbcTemplate;
    private final IdentityIntegrationEventPublisherPort integrationEventPublisher;
    private final Clock clock;

    /** @return number of deletion events re-published in this pass. */
    public int redriveDue() {
        Instant now = clock.instant();
        List<Candidate> candidates = jdbcTemplate.query(CANDIDATES_SQL, (rs, rowNum) -> {
            Timestamp completed = rs.getTimestamp("completed_at");
            Timestamp lastRedrive = rs.getTimestamp("last_redrive_at");
            return new Candidate(rs.getString("user_id"),
                    completed == null ? null : completed.toInstant(),
                    lastRedrive == null ? null : lastRedrive.toInstant());
        }, Timestamp.from(now.minus(RETENTION)));

        Set<String> seenUsers = new LinkedHashSet<>();
        int redriven = 0;
        for (Candidate candidate : candidates) {
            if (candidate.completedAt() == null || !seenUsers.add(candidate.userId())) {
                continue;
            }
            if (!isDue(candidate.completedAt(), candidate.lastRedriveAt(), now)) {
                continue;
            }
            try {
                integrationEventPublisher.publishAccountDeleted(candidate.userId());
                jdbcTemplate.update(MARK_REDRIVEN_SQL, Timestamp.from(now), candidate.userId());
                redriven++;
            } catch (RuntimeException ex) {
                // Keep last_redrive_at untouched so the next sweep retries this account.
                log.error("Failed to re-publish account deletion event", ex);
            }
            if (redriven >= BATCH_SIZE) {
                break;
            }
        }
        return redriven;
    }

    static boolean isDue(Instant completedAt, Instant lastRedriveAt, Instant now) {
        if (completedAt == null || !completedAt.isAfter(now.minus(RETENTION))) {
            return false;
        }
        Instant baseline = lastRedriveAt == null ? completedAt : lastRedriveAt;
        Duration interval = intervalFor(Duration.between(completedAt, now));
        return !baseline.plus(interval).isAfter(now);
    }

    static Duration intervalFor(Duration age) {
        if (age.compareTo(FAST_WINDOW) < 0) {
            return FAST_INTERVAL;
        }
        if (age.compareTo(MEDIUM_WINDOW) < 0) {
            return MEDIUM_INTERVAL;
        }
        return SLOW_INTERVAL;
    }

    record Candidate(String userId, Instant completedAt, Instant lastRedriveAt) {
    }
}
