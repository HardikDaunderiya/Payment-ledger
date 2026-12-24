package com.hardik.payledger.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Base for integration tests: the whole app on a random port, talking to real
 * Postgres and Kafka in Docker (Testcontainers). Containers start once per JVM
 * and are shared by every test class; Ryuk removes them afterwards.
 *
 * <p>Timings are shortened (no issuer latency, 10 ms retry waits, 100 ms Kafka
 * backoff, 100 ms outbox polling) but the retry and breaker <em>counts</em> are
 * the production ones from application.yml.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "payledger.issuer.latency-ms=0",
        "payledger.outbox.poll-interval-ms=100",
        "payledger.kafka.settlement-retry-backoff-ms=100",
        "resilience4j.retry.instances.issuer.wait-duration=10ms",
        // Enough retries that every racing request ends in success or INSUFFICIENT_FUNDS,
        // never CONCURRENT_MODIFICATION, so the concurrency test can assert exact counts.
        "payledger.retry.max-attempts=10",
        "logging.level.com.hardik.payledger=INFO",
        "logging.level.org.apache.kafka=WARN",
})
public abstract class IntegrationTest {

    protected static final String TOPIC = "payledger.transactions";
    protected static final String DEAD_LETTER_TOPIC = TOPIC + ".DLT";

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.4-alpine");
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected JdbcTemplate jdbc;

    /** PRD Section 4 invariants, checked after every integration test across the whole database. */
    @AfterEach
    void ledgerInvariantsHold() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (
                    SELECT transaction_id FROM ledger_entries GROUP BY transaction_id
                    HAVING sum(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END) <> 0
                ) unbalanced""", Long.class))
                .as("transactions whose legs don't sum to zero").isZero();
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(balance_minor), 0) FROM accounts", Long.class))
                .as("sum of all account balances").isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM accounts WHERE kind = 'USER_AVAILABLE' AND balance_minor < 0", Long.class))
                .as("overdrawn users").isZero();
    }

    // --- accounts -----------------------------------------------------------

    protected String merchant() {
        return post("/api/v1/accounts", Map.of("ownerRef", unique("merchant"), "kind", "MERCHANT", "currency", "INR"), null)
                .getBody().get("id").asText();
    }

    /** Creates a user (available + held pair) and funds it; returns the USER_AVAILABLE id. */
    protected String fundedUser(long amountMinor) {
        String id = post("/api/v1/accounts",
                Map.of("ownerRef", unique("user"), "kind", "USER_AVAILABLE", "currency", "INR"), null)
                .getBody().get("id").asText();
        post("/api/v1/accounts/" + id + "/fund", Map.of("amountMinor", amountMinor), null);
        return id;
    }

    protected long available(String userId) {
        return get("/api/v1/accounts/" + userId).get("available").asLong();
    }

    protected long held(String userId) {
        return get("/api/v1/accounts/" + userId).get("held").asLong();
    }

    protected long balance(String accountId) {
        return get("/api/v1/accounts/" + accountId).get("balanceMinor").asLong();
    }

    // --- payments -----------------------------------------------------------

    protected ResponseEntity<JsonNode> authorize(String payer, String payee, long amountMinor, String key) {
        return post("/api/v1/payments/authorize", Map.of("payerAccountId", payer, "payeeAccountId", payee,
                "amountMinor", amountMinor, "currency", "INR"), key);
    }

    protected ResponseEntity<JsonNode> capture(String paymentId, String key) {
        return post("/api/v1/payments/" + paymentId + "/capture", null, key);
    }

    protected ResponseEntity<JsonNode> refund(String paymentId, String key) {
        return post("/api/v1/payments/" + paymentId + "/refund", null, key);
    }

    protected ResponseEntity<JsonNode> reverse(String paymentId, String key) {
        return post("/api/v1/payments/" + paymentId + "/reverse", null, key);
    }

    /** Authorizes and captures {@code amountMinor}; returns the payment id. */
    protected String capturedPayment(String payer, String payee, long amountMinor) {
        String id = authorize(payer, payee, amountMinor, key()).getBody().get("transactionId").asText();
        assertThat(capture(id, key()).getStatusCode().value()).isEqualTo(200);
        return id;
    }

    protected String status(String transactionId) {
        return get("/api/v1/transactions/" + transactionId).get("status").asText();
    }

    protected void awaitStatus(String transactionId, String expected) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> assertThat(status(transactionId)).isEqualTo(expected));
    }

    // --- Kafka --------------------------------------------------------------

    /**
     * Waits until every outbox event is published and the settlement consumer has
     * processed everything on the topic, so one test's events can't leak into the next.
     */
    protected void awaitSettlementIdle() {
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL", Long.class))
                    .as("unpublished outbox events").isZero();
            assertThat(settlementLag()).as("settlement consumer lag").isZero();
        });
    }

    private long settlementLag() throws Exception {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            Map<TopicPartition, OffsetAndMetadata> committed =
                    admin.listConsumerGroupOffsets("settlement").partitionsToOffsetAndMetadata().get();
            Map<TopicPartition, OffsetSpec> request = new HashMap<>();
            admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC).partitions()
                    .forEach(p -> request.put(new TopicPartition(TOPIC, p.partition()), OffsetSpec.latest()));
            long lag = 0;
            for (var end : admin.listOffsets(request).all().get().entrySet()) {
                OffsetAndMetadata done = committed.get(end.getKey());
                lag += end.getValue().offset() - (done == null ? 0 : done.offset());
            }
            return lag;
        }
    }

    /** Everything currently on the dead-letter topic. */
    protected List<ConsumerRecord<String, String>> deadLetters() {
        return records(DEAD_LETTER_TOPIC);
    }

    /** Everything currently on {@code topic}. */
    protected List<ConsumerRecord<String, String>> records(String topic) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            int emptyPolls = 0;
            while (emptyPolls < 2) {
                var batch = consumer.poll(Duration.ofMillis(300));
                if (batch.isEmpty()) {
                    emptyPolls++;
                }
                batch.forEach(records::add);
            }
        }
        return records;
    }

    // --- HTTP ---------------------------------------------------------------

    protected ResponseEntity<JsonNode> post(String path, Object body, String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.add("Idempotency-Key", idempotencyKey);
        }
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    protected JsonNode get(String path) {
        return http.getForEntity(path, JsonNode.class).getBody();
    }

    protected static String key() {
        return UUID.randomUUID().toString();
    }

    protected static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
