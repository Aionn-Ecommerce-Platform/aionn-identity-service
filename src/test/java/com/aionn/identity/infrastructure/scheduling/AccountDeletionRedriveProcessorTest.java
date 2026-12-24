package com.aionn.identity.infrastructure.scheduling;

import com.aionn.identity.application.port.out.integration.IdentityIntegrationEventPublisherPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountDeletionRedriveProcessorTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private IdentityIntegrationEventPublisherPort integrationEventPublisher;

    private AccountDeletionRedriveProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new AccountDeletionRedriveProcessor(
                jdbcTemplate, integrationEventPublisher, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @SuppressWarnings("unchecked")
    private void stubCandidates(AccountDeletionRedriveProcessor.Candidate... candidates) {
        when(jdbcTemplate.query(anyString(),
                ArgumentMatchers.<RowMapper<AccountDeletionRedriveProcessor.Candidate>>any(),
                any(Object[].class)))
                .thenReturn(List.of(candidates));
    }

    private static AccountDeletionRedriveProcessor.Candidate candidate(
            String userId, Duration age, Duration sinceLastRedrive) {
        Instant completedAt = NOW.minus(age);
        Instant lastRedriveAt = sinceLastRedrive == null ? null : NOW.minus(sinceLastRedrive);
        return new AccountDeletionRedriveProcessor.Candidate(userId, completedAt, lastRedriveAt);
    }

    @Test
    void publishesOnlyDueCandidatesAndAdvancesTheirRedriveState() {
        stubCandidates(
                candidate("user-fast-due", Duration.ofMinutes(30), null),
                candidate("user-fresh", Duration.ofMinutes(5), null),
                candidate("user-just-redriven", Duration.ofMinutes(20), Duration.ofMinutes(2)),
                candidate("user-hourly-not-due", Duration.ofHours(2), Duration.ofMinutes(30)),
                candidate("user-old-due", Duration.ofDays(2), Duration.ofHours(7)),
                candidate("user-old-not-due", Duration.ofDays(2), Duration.ofHours(2)));

        int redriven = processor.redriveDue();

        assertThat(redriven).isEqualTo(2);
        verify(integrationEventPublisher).publishAccountDeleted("user-fast-due");
        verify(integrationEventPublisher).publishAccountDeleted("user-old-due");
        verify(integrationEventPublisher, never()).publishAccountDeleted("user-fresh");
        verify(integrationEventPublisher, never()).publishAccountDeleted("user-just-redriven");
        verify(integrationEventPublisher, never()).publishAccountDeleted("user-hourly-not-due");
        verify(integrationEventPublisher, never()).publishAccountDeleted("user-old-not-due");
        verify(jdbcTemplate).update(contains("last_redrive_at"), eq(Timestamp.from(NOW)), eq("user-fast-due"));
        verify(jdbcTemplate).update(contains("last_redrive_at"), eq(Timestamp.from(NOW)), eq("user-old-due"));
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class), eq("user-fresh"));
    }

    @Test
    void failedPublishIsNotMarkedAndDoesNotStopOtherCandidates() {
        stubCandidates(
                candidate("user-fail", Duration.ofMinutes(30), null),
                candidate("user-ok", Duration.ofMinutes(30), null));
        doThrow(new IllegalStateException("outbox unavailable"))
                .when(integrationEventPublisher).publishAccountDeleted("user-fail");

        assertThatCode(() -> assertThat(processor.redriveDue()).isEqualTo(1))
                .doesNotThrowAnyException();

        verify(integrationEventPublisher).publishAccountDeleted("user-fail");
        verify(integrationEventPublisher).publishAccountDeleted("user-ok");
        verify(jdbcTemplate, never()).update(anyString(), any(), eq("user-fail"));
        verify(jdbcTemplate).update(contains("last_redrive_at"), eq(Timestamp.from(NOW)), eq("user-ok"));
    }

    @Test
    void duplicateCompletedRowsForTheSameUserPublishOnce() {
        stubCandidates(
                candidate("user-1", Duration.ofMinutes(30), null),
                candidate("user-1", Duration.ofMinutes(20), null));

        int redriven = processor.redriveDue();

        assertThat(redriven).isEqualTo(1);
        verify(integrationEventPublisher, times(1)).publishAccountDeleted("user-1");
    }

    @Test
    void policyAppliesAgingCadenceAndRetentionWindow() {
        assertThat(AccountDeletionRedriveProcessor.intervalFor(Duration.ofMinutes(30)))
                .isEqualTo(Duration.ofMinutes(10));
        assertThat(AccountDeletionRedriveProcessor.intervalFor(Duration.ofHours(2)))
                .isEqualTo(Duration.ofHours(1));
        assertThat(AccountDeletionRedriveProcessor.intervalFor(Duration.ofDays(2)))
                .isEqualTo(Duration.ofHours(6));

        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofMinutes(5)), null, NOW)).isFalse();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofMinutes(11)), null, NOW)).isTrue();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(59)), NOW)).isFalse();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofMinutes(61)), NOW)).isTrue();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofDays(2)), NOW.minus(Duration.ofHours(5)), NOW)).isFalse();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofDays(2)), NOW.minus(Duration.ofHours(7)), NOW)).isTrue();
        assertThat(AccountDeletionRedriveProcessor.isDue(
                NOW.minus(Duration.ofDays(7)).minusSeconds(1), null, NOW)).isFalse();
        assertThat(AccountDeletionRedriveProcessor.isDue(null, null, NOW)).isFalse();
    }
}
