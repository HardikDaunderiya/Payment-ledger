package com.hardik.payledger.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hardik.payledger.account.Account;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.common.PayLedgerException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class IdempotencyServiceTest {

    record Result(UUID transactionId, String status) implements IdempotentResult {
    }

    record Body(long amountMinor) {
    }

    private final InMemoryIdempotencyStore store = new InMemoryIdempotencyStore();
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final IdempotencyService service = new IdempotencyService(
            store, new OptimisticRetry(txManager, 3, 0), txManager, new ObjectMapper());

    private final AtomicInteger runs = new AtomicInteger();
    private final UUID txnId = UUID.randomUUID();

    private Supplier<Result> succeeding() {
        return () -> {
            runs.incrementAndGet();
            return new Result(txnId, "AUTHORIZED");
        };
    }

    private ResponseEntity<Result> call(String key, String operation, Object request, Supplier<Result> action) {
        return service.execute(key, operation, request, HttpStatus.CREATED, Result.class, action);
    }

    @Test
    void firstRequestRunsTheActionAndReturnsItsResult() {
        ResponseEntity<Result> response = call("k1", "authorize", new Body(500), succeeding());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(new Result(txnId, "AUTHORIZED"));
        assertThat(response.getHeaders().containsKey(IdempotencyService.REPLAYED_HEADER)).isFalse();
        assertThat(runs).hasValue(1);
    }

    @Test
    void replayReturnsTheStoredResponseWithoutRunningTheActionAgain() {
        call("k1", "authorize", new Body(500), succeeding());

        ResponseEntity<Result> replay = call("k1", "authorize", new Body(500), succeeding());

        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getBody()).isEqualTo(new Result(txnId, "AUTHORIZED"));
        assertThat(replay.getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(runs).hasValue(1);
    }

    @Test
    void sameKeyWithADifferentBodyIsAConflict() {
        call("k1", "authorize", new Body(500), succeeding());

        assertErrorCode(() -> call("k1", "authorize", new Body(999), succeeding()), ErrorCode.IDEMPOTENCY_CONFLICT);
        assertThat(runs).hasValue(1);
    }

    @Test
    void sameKeyOnADifferentOperationIsAConflict() {
        call("k1", "authorize", new Body(500), succeeding());

        assertErrorCode(() -> call("k1", "capture", new Body(500), succeeding()), ErrorCode.IDEMPOTENCY_CONFLICT);
        assertThat(runs).hasValue(1);
    }

    @Test
    void keyStillInFlightIsRejected() {
        // An identical request holds the key and hasn't finished yet.
        store.tryClaim("k1", IdempotencyService.fingerprint(new ObjectMapper(), "authorize", new Body(500)));

        assertErrorCode(() -> call("k1", "authorize", new Body(500), succeeding()), ErrorCode.IDEMPOTENCY_IN_PROGRESS);
        assertThat(runs).hasValue(0);
    }

    @Test
    void businessErrorIsStoredAndReplayedWithoutRunningAgain() {
        Supplier<Result> insufficient = () -> {
            runs.incrementAndGet();
            throw new PayLedgerException(ErrorCode.INSUFFICIENT_FUNDS, "balance would be -100");
        };

        assertErrorCode(() -> call("k1", "authorize", new Body(500), insufficient), ErrorCode.INSUFFICIENT_FUNDS);
        assertThatThrownBy(() -> call("k1", "authorize", new Body(500), insufficient))
                .isInstanceOf(PayLedgerException.class)
                .hasMessage("balance would be -100");
        assertThat(runs).hasValue(1);
    }

    @Test
    void exhaustedVersionConflictsReleaseTheKeySoTheClientCanRetry() {
        Supplier<Result> alwaysConflicting = () -> {
            runs.incrementAndGet();
            throw new ObjectOptimisticLockingFailureException(Account.class, UUID.randomUUID());
        };
        assertErrorCode(() -> call("k1", "authorize", new Body(500), alwaysConflicting),
                ErrorCode.CONCURRENT_MODIFICATION);

        ResponseEntity<Result> retried = call("k1", "authorize", new Body(500), succeeding());

        assertThat(retried.getBody()).isEqualTo(new Result(txnId, "AUTHORIZED"));
        assertThat(runs).hasValue(4); // 3 conflicting attempts + 1 success
    }

    @Test
    void unexpectedErrorReleasesTheKey() {
        Supplier<Result> broken = () -> {
            runs.incrementAndGet();
            throw new IllegalStateException("db down");
        };
        assertThatThrownBy(() -> call("k1", "authorize", new Body(500), broken))
                .isInstanceOf(IllegalStateException.class);

        call("k1", "authorize", new Body(500), succeeding());

        assertThat(runs).hasValue(2);
    }

    @Test
    void blankKeyIsRejected() {
        assertErrorCode(() -> call("  ", "authorize", new Body(500), succeeding()), ErrorCode.VALIDATION_FAILED);
        assertThat(runs).hasValue(0);
    }

    @Test
    void keyLongerThan128CharactersIsRejected() {
        assertErrorCode(() -> call("x".repeat(129), "authorize", new Body(500), succeeding()),
                ErrorCode.VALIDATION_FAILED);
        assertThat(runs).hasValue(0);
    }

    private static void assertErrorCode(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(PayLedgerException.class)
                .satisfies(ex -> assertThat(((PayLedgerException) ex).getCode()).isEqualTo(expected));
    }
}
