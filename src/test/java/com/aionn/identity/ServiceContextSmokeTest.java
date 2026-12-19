package com.aionn.identity;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "eureka.client.enabled=false",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db",
        "identity.mfa.encryption-key=local-mfa-key-change-me-32chars",
        "identity.jwt.secret=local-jwt-secret-change-me-32bytes!",
        "CLOUDINARY_CLOUD_NAME=local-cloud",
        "CLOUDINARY_API_KEY=local-key",
        "CLOUDINARY_API_SECRET=local-secret",
        "IDENTITY_KYC_SHUFTI_CLIENT_ID=local-client",
        "IDENTITY_KYC_SHUFTI_SECRET_KEY=local-secret",
        "IDENTITY_KYC_SHUFTI_CALLBACK_URL=http://localhost/kyc/callback",
        "IDENTITY_AUTH_GOOGLE_CLIENT_ID=local-google-client",
        "CAPTCHA_GOOGLE_SECRET_KEY=local-captcha-secret",
        "TWILIO_ACCOUNT_SID=local-twilio-sid",
        "TWILIO_AUTH_TOKEN=local-twilio-token",
        "TWILIO_FROM_PHONE_NUMBER=+10000000000",
        "management.health.redis.enabled=false"
})
@Testcontainers
class ServiceContextSmokeTest {

    @SuppressWarnings("resource")
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @SuppressWarnings("resource")
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Test
    void contextLoads() {
    }
}
