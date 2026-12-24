package com.aionn.identity.infrastructure.persistence;

import com.aionn.contracts.event.IntegrationEvent;
import com.aionn.platform.infrastructure.outbox.OutboxEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.aionn.identity.domain.valueobject.FeedbackCategory;
import com.aionn.identity.domain.valueobject.FeedbackStatus;
import com.aionn.identity.infrastructure.persistence.entity.UserFeedbackEntity;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the JPA repository against real PostgreSQL with the production Flyway migrations, and
 * checks that the shared outbox/inbox tables are migrated on this service's own database.
 */
@DataJpaTest
@Testcontainers
@EntityScan("com.aionn.identity.infrastructure.persistence.entity")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserFeedbackRepositoryIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @SuppressWarnings("resource")
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_it")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.locations", () -> "classpath:db");
    }

    @Autowired
    private com.aionn.identity.infrastructure.persistence.repository.feedback.UserFeedbackRepository repository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManager entityManager;

    @Test
    void savesAndQueriesUserFeedbackOnMigratedPostgres() {
        UserFeedbackEntity older = UserFeedbackEntity.builder()
                .feedbackId("fb-1").userId("user-1").category(FeedbackCategory.GENERAL)
                .subject("Question").content("Hello support").rating((short) 5)
                .contactEmail("buyer@example.test").status(FeedbackStatus.OPEN).build();
        repository.saveAndFlush(older);
        entityManager.clear();

        UserFeedbackEntity reloaded = repository.findById("fb-1").orElseThrow();
        assertThat(reloaded.getUserId()).isEqualTo("user-1");
        assertThat(reloaded.getCategory()).isEqualTo(FeedbackCategory.GENERAL);
        assertThat(reloaded.getStatus()).isEqualTo(FeedbackStatus.OPEN);
        assertThat(reloaded.getContactEmail()).isEqualTo("buyer@example.test");
        assertThat(reloaded.getContent()).isEqualTo("Hello support");
        assertThat(reloaded.getRating()).isEqualTo((short) 5);

        UserFeedbackEntity newer = UserFeedbackEntity.builder()
                .feedbackId("fb-2").userId("user-1").category(FeedbackCategory.BUG)
                .subject("Bug").content("Something broke").rating((short) 3)
                .status(FeedbackStatus.OPEN).build();
        repository.saveAndFlush(newer);
        jdbcTemplate.update("UPDATE user_feedbacks SET created_at = NOW() - INTERVAL '1 hour' WHERE feedback_id = 'fb-1'");
        entityManager.clear();

        List<UserFeedbackEntity> byUser = repository.findByUserIdOrderByCreatedAtDesc("user-1");
        assertThat(byUser).extracting(UserFeedbackEntity::getFeedbackId)
                .containsExactly("fb-2", "fb-1");
    }

    @Test
    void outboxAndInboxTablesAreMigratedOnThisServiceDatabase() {
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        OutboxEventStore store = new OutboxEventStore(jdbcTemplate, mapper);
        SmokeEvent event = new SmokeEvent("evt-smoke", NOW);
        store.append(event);
        store.append(event);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_id = ?", Long.class, "evt-smoke"))
                .isEqualTo(1);
        assertThat(insertInbox("consumer-1", "evt-smoke")).isEqualTo(1);
        assertThat(insertInbox("consumer-1", "evt-smoke")).isZero();
    }

    private int insertInbox(String consumerId, String eventId) {
        return jdbcTemplate.update(
                "INSERT INTO event_inbox (consumer_id, event_id) VALUES (?, ?) "
                        + "ON CONFLICT (consumer_id, event_id) DO NOTHING", consumerId, eventId);
    }

    private record SmokeEvent(String eventId, Instant occurredAt) implements IntegrationEvent {
    }
}
