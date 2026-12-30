package com.aionn.identity.infrastructure.persistence;

import com.aionn.identity.infrastructure.persistence.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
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

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that phone uniqueness lookups find legacy verbatim phone rows (local, plus-less or
 * formatted) when a canonical E.164 number is checked against real PostgreSQL.
 */
@DataJpaTest
@Testcontainers
@EntityScan("com.aionn.identity.infrastructure.persistence.entity")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserRepositoryPhoneEquivalenceIntegrationTest {

    private static final Set<String> CANONICAL_EQUIVALENTS = Set.of(
            "+84912345678", "84912345678", "0912345678", "912345678");

    @SuppressWarnings("resource")
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_phone_it")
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
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanUsers() {
        jdbcTemplate.update("DELETE FROM user_roles");
        jdbcTemplate.update("DELETE FROM users");
    }

    private void insertUser(String userId, String phone, boolean deleted) {
        jdbcTemplate.update(
                "INSERT INTO users (user_id, phone, username, status, deleted_at) "
                        + "VALUES (?, ?, ?, 'ACTIVE', CASE WHEN ? THEN NOW() ELSE NULL END)",
                userId, phone, "user-" + userId, deleted);
    }

    @Test
    void detectsLegacyLocalPhoneWhenCheckingCanonicalEquivalentForms() {
        insertUser("legacy-local", "0912345678", false);

        assertThat(userRepository.existsByPhoneEquivalent(CANONICAL_EQUIVALENTS)).isTrue();
        assertThat(userRepository.existsByPhoneEquivalent(List.of("+84912345678"))).isFalse();
    }

    @Test
    void detectsLegacyFormattedPhoneWhenCheckingCanonicalEquivalentForms() {
        insertUser("legacy-formatted", "0912 345-678", false);

        assertThat(userRepository.existsByPhoneEquivalent(CANONICAL_EQUIVALENTS)).isTrue();
        assertThat(userRepository.existsByPhoneEquivalentExcludingUser(
                CANONICAL_EQUIVALENTS, "someone-else")).isTrue();
    }

    @Test
    void excludesTheRequestingUserFromEquivalentPhoneChecks() {
        insertUser("legacy-local", "0912345678", false);

        assertThat(userRepository.existsByPhoneEquivalentExcludingUser(
                CANONICAL_EQUIVALENTS, "legacy-local")).isFalse();
    }

    @Test
    void ignoresSoftDeletedUsersWhenCheckingEquivalentPhones() {
        insertUser("deleted-user", "0912345678", true);

        assertThat(userRepository.existsByPhoneEquivalent(CANONICAL_EQUIVALENTS)).isFalse();
    }
}
