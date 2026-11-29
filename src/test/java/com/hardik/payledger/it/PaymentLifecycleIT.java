package com.hardik.payledger.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** PRD Section 14, integration scenarios 1–5, over HTTP against real Postgres. */
class PaymentLifecycleIT extends IntegrationTest {

    @Test
    void authorizeThenCaptureMovesMoneyThroughHeldToTheMerchant() {
        String user = fundedUser(10_000);
        String merchant = merchant();

        ResponseEntity<JsonNode> authorized = authorize(user, merchant, 2_500, key());
        assertThat(authorized.getStatusCode().value()).isEqualTo(201);
        assertThat(authorized.getBody().get("status").asText()).isEqualTo("AUTHORIZED");
        assertThat(available(user)).isEqualTo(7_500);
        assertThat(held(user)).isEqualTo(2_500);

        String paymentId = authorized.getBody().get("transactionId").asText();
        ResponseEntity<JsonNode> captured = capture(paymentId, key());
        assertThat(captured.getBody().get("status").asText()).isEqualTo("CAPTURED");
        assertThat(available(user)).isEqualTo(7_500);
        assertThat(held(user)).isZero();
        assertThat(balance(merchant)).isEqualTo(2_500);

        awaitStatus(paymentId, "SETTLED"); // no settlement left in flight for the next test
    }

    @Test
    void replayingAnAuthorizeWithTheSameKeyReturnsTheStoredResponseAndPostsOnce() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String key = key();

        ResponseEntity<JsonNode> first = authorize(user, merchant, 2_500, key);
        ResponseEntity<JsonNode> replay = authorize(user, merchant, 2_500, key);

        assertThat(replay.getStatusCode().value()).isEqualTo(201);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(replay.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(paymentsWithKey(key)).isEqualTo(1);
        assertThat(available(user)).isEqualTo(7_500);
    }

    @Test
    void tenParallelRequestsWithTheSameKeyPostOnce() throws Exception {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String key = key();

        List<Integer> statuses = inParallel(10, i -> authorize(user, merchant, 1_000, key).getStatusCode().value());

        assertThat(paymentsWithKey(key)).isEqualTo(1);
        assertThat(available(user)).isEqualTo(9_000);
        // One request posts; the rest either replay it (201) or are told it's still in flight (409).
        assertThat(statuses).contains(201).allMatch(s -> s == 201 || s == 409);
    }

    @Test
    void sameKeyWithADifferentBodyIsAConflictAndMovesNothing() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String key = key();
        authorize(user, merchant, 2_500, key);

        ResponseEntity<JsonNode> reused = authorize(user, merchant, 9_999, key);

        assertThat(reused.getStatusCode().value()).isEqualTo(409);
        assertThat(reused.getBody().at("/error/code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(available(user)).isEqualTo(7_500);
    }

    @Test
    void thirtyParallelAuthorizationsAgainstTenAffordableNeverOverdraw() throws Exception {
        String user = fundedUser(10_000);
        String merchant = merchant();

        List<Integer> statuses = inParallel(30, i -> authorize(user, merchant, 1_000, key()).getStatusCode().value());

        Map<Integer, Long> byStatus = statuses.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        assertThat(byStatus).containsEntry(201, 10L).containsEntry(422, 20L).hasSize(2);
        assertThat(available(user)).isZero();
        assertThat(held(user)).isEqualTo(10_000); // no lost update: every success is in held
    }

    @Test
    void refundAfterCaptureRestoresTheAvailableBalance() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String paymentId = capturedPayment(user, merchant, 3_000);
        awaitStatus(paymentId, "SETTLED");

        ResponseEntity<JsonNode> refunded = refund(paymentId, key());

        assertThat(refunded.getBody().get("status").asText()).isEqualTo("REFUNDED");
        assertThat(refunded.getBody().get("refundedMinor").asLong()).isEqualTo(3_000);
        assertThat(available(user)).isEqualTo(10_000);
        assertThat(balance(merchant)).isZero();
    }

    @Test
    void reverseBeforeCaptureReleasesTheHold() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String paymentId = authorize(user, merchant, 4_000, key()).getBody().get("transactionId").asText();

        ResponseEntity<JsonNode> reversed = reverse(paymentId, key());

        assertThat(reversed.getBody().get("status").asText()).isEqualTo("REVERSED");
        assertThat(available(user)).isEqualTo(10_000);
        assertThat(held(user)).isZero();
        assertThat(capture(paymentId, key()).getBody().at("/error/code").asText()).isEqualTo("INVALID_STATE");
    }

    private long paymentsWithKey(String key) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM transactions WHERE type = 'AUTHORIZE' AND idempotency_key = ?", Long.class, key);
    }

    /** Runs {@code n} calls released at the same instant, to maximise contention. */
    private static <T> List<T> inParallel(int n, Function<Integer, T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = IntStream.range(0, n)
                    .mapToObj(i -> pool.submit((Callable<T>) () -> {
                        start.await();
                        return call.apply(i);
                    }))
                    .toList();
            start.countDown();
            List<T> results = new java.util.ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
