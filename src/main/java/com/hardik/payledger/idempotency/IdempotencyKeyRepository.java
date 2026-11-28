package com.hardik.payledger.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    /**
     * Claims a key with a single atomic statement. Of two concurrent requests with
     * the same key, exactly one gets 1 back; the other gets 0 and no error.
     */
    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (key, request_hash, state, created_at)
            VALUES (:key, :requestHash, 'IN_PROGRESS', :createdAt)
            ON CONFLICT (key) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("key") String key,
                       @Param("requestHash") String requestHash,
                       @Param("createdAt") long createdAt);
}
