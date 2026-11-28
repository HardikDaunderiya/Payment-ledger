package com.hardik.payledger.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hardik.payledger.common.ErrorCode;
import com.hardik.payledger.common.ErrorResponse;
import com.hardik.payledger.common.OptimisticRetry;
import com.hardik.payledger.common.PayLedgerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

/**
 * Exactly-once execution per Idempotency-Key.
 *
 * <ol>
 *   <li>Claim the key (own transaction, committed at once so duplicates see it).</li>
 *   <li>Run the action and mark the key DONE <em>in the same transaction</em>, so
 *       the ledger posting and the stored response commit together or not at all.
 *       Version conflicts re-run this step via {@link OptimisticRetry}.</li>
 *   <li>Repeats with the same key and request get the stored response back.
 *       Same key with a different request is a conflict.</li>
 * </ol>
 *
 * Business errors (insufficient funds, invalid state) are stored and replayed
 * too. Retryable failures (lost every retry, unexpected errors) release the key
 * so the client can try again with it.
 *
 * <p>Known gap: if the process dies between steps 1 and 2 the key stays
 * IN_PROGRESS for good. The Redis TTL lock (Stretch tier) is the planned fix.
 */
@Service
public class IdempotencyService {

    /** Set to {@code true} on responses served from the stored copy. */
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    static final int MAX_KEY_LENGTH = 128;

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private final IdempotencyStore store;
    private final OptimisticRetry retry;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyStore store,
                              OptimisticRetry retry,
                              PlatformTransactionManager transactionManager,
                              ObjectMapper objectMapper) {
        this.store = store;
        this.retry = retry;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.objectMapper = objectMapper;
    }

    /**
     * @param operation name of the endpoint, part of the fingerprint so a key can't be reused across endpoints
     * @param request   everything that identifies the request (path id and body); serialized into the fingerprint
     */
    public <T extends IdempotentResult> ResponseEntity<T> execute(String key,
                                                                  String operation,
                                                                  Object request,
                                                                  HttpStatus successStatus,
                                                                  Class<T> responseType,
                                                                  Supplier<T> action) {
        validateKey(key);
        String requestHash = fingerprint(objectMapper, operation, request);

        Boolean claimed = transactionTemplate.execute(status -> store.tryClaim(key, requestHash));
        if (!Boolean.TRUE.equals(claimed)) {
            return replay(key, requestHash, responseType);
        }

        try {
            T result = retry.run(() -> {
                T value = action.get();
                store.complete(key, successStatus.value(), toJson(value), value.transactionId());
                return value;
            });
            return ResponseEntity.status(successStatus).body(result);
        } catch (PayLedgerException e) {
            if (isFinal(e.getCode())) {
                String body = toJson(ErrorResponse.of(e.getCode(), e.getMessage()));
                afterFailure(e, () -> store.complete(key, e.getCode().status().value(), body, null));
            } else {
                afterFailure(e, () -> store.release(key));
            }
            throw e;
        } catch (RuntimeException e) {
            afterFailure(e, () -> store.release(key));
            throw e;
        }
    }

    private <T> ResponseEntity<T> replay(String key, String requestHash, Class<T> responseType) {
        IdempotencyKey stored = transactionTemplate.execute(status -> store.find(key).orElse(null));
        if (stored == null) {
            // The request that held the key failed and released it between our claim and this read.
            throw new PayLedgerException(ErrorCode.IDEMPOTENCY_IN_PROGRESS,
                    "A request with this Idempotency-Key just finished; retry");
        }
        if (!stored.getRequestHash().equals(requestHash)) {
            throw new PayLedgerException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used for a different request");
        }
        if (stored.getState() == IdempotencyState.IN_PROGRESS) {
            throw new PayLedgerException(ErrorCode.IDEMPOTENCY_IN_PROGRESS,
                    "A request with this Idempotency-Key is still being processed; retry shortly");
        }

        HttpStatus status = HttpStatus.valueOf(stored.getResponseStatus());
        if (status.is2xxSuccessful()) {
            return ResponseEntity.status(status)
                    .header(REPLAYED_HEADER, "true")
                    .body(fromJson(stored.getResponseBody(), responseType));
        }
        ErrorResponse error = fromJson(stored.getResponseBody(), ErrorResponse.class);
        throw new PayLedgerException(ErrorCode.valueOf(error.error().code()), error.error().message());
    }

    /** Errors that would come out the same on a re-run are stored; the rest release the key. */
    private static boolean isFinal(ErrorCode code) {
        return code != ErrorCode.CONCURRENT_MODIFICATION && !code.status().is5xxServerError();
    }

    /** Records the outcome of a failed request without letting a cleanup failure hide the original error. */
    private void afterFailure(RuntimeException original, Runnable bookkeeping) {
        try {
            transactionTemplate.executeWithoutResult(status -> bookkeeping.run());
        } catch (RuntimeException cleanupFailure) {
            log.error("Could not update idempotency key after a failed request", cleanupFailure);
            original.addSuppressed(cleanupFailure);
        }
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new PayLedgerException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key header must not be blank");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new PayLedgerException(ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters");
        }
    }

    static String fingerprint(ObjectMapper objectMapper, String operation, Object request) {
        try {
            String canonical = operation + "\n" + objectMapper.writeValueAsString(request);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not fingerprint request", e);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize response", e);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read stored response", e);
        }
    }
}
