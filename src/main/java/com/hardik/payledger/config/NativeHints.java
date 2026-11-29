package com.hardik.payledger.config;

import com.hardik.payledger.account.dto.AccountResponse;
import com.hardik.payledger.account.dto.CreateAccountRequest;
import com.hardik.payledger.account.dto.FundRequest;
import com.hardik.payledger.account.dto.LedgerEntryResponse;
import com.hardik.payledger.common.ErrorResponse;
import com.hardik.payledger.payment.dto.AuthorizeRequest;
import com.hardik.payledger.payment.dto.CaptureRequest;
import com.hardik.payledger.payment.dto.PaymentDetailResponse;
import com.hardik.payledger.payment.dto.PaymentResponse;
import com.hardik.payledger.payment.dto.RefundRequest;
import com.hardik.payledger.settlement.IssuerStubSettings;
import com.hardik.payledger.settlement.IssuerStubSettingsRequest;
import com.hardik.payledger.settlement.IssuerUnavailableException;
import com.hardik.payledger.stats.StatsResponse;
import com.hardik.payledger.transaction.TransactionEvent;
import com.hardik.payledger.transaction.dto.TransactionResponse;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;

/**
 * What the GraalVM native image can't find by itself. Spring's AOT step already covers beans,
 * controller signatures and JPA entities; these types are reached only by reflection or JSON.
 * Has no effect on the JVM build.
 *
 * <p>Hibernate also creates an array of every basic type the entities use (UUID[], enum arrays...)
 * while the SessionFactory starts. Those need GraalVM's "unsafeAllocated", which Spring 6.1's hint
 * API can't express, so they are listed in
 * {@code META-INF/native-image/com.hardik/payledger-entities/reflect-config.json}.
 */
@Configuration(proxyBeanMethods = false)
@ImportRuntimeHints(NativeHints.Registrar.class)
@RegisterReflectionForBinding({
        // Written to the outbox and read back by the settlement listener with an ObjectMapper.
        TransactionEvent.class,
        // Stored under an idempotency key and replayed from JSON; also fingerprinted as JSON.
        PaymentResponse.class, AuthorizeRequest.class, CaptureRequest.class, RefundRequest.class,
        // Built by the exception handler as a plain Object body.
        ErrorResponse.class,
        // Covered by controller inference today; listed so a refactor can't silently drop them.
        PaymentDetailResponse.class, AccountResponse.class, CreateAccountRequest.class, FundRequest.class,
        LedgerEntryResponse.class, TransactionResponse.class, StatsResponse.class,
        IssuerStubSettings.class, IssuerStubSettingsRequest.class,
})
class NativeHints {

    static class Registrar implements RuntimeHintsRegistrar {
        @Override
        public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
            // Named in application.yml (Resilience4j record-/retry-exceptions) and loaded by name.
            hints.reflection().registerType(IssuerUnavailableException.class);
            // Created by class name for a TLS connection; Neon requires sslmode=require.
            hints.reflection().registerType(TypeReference.of("org.postgresql.ssl.LibPQFactory"),
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS);
            // Kafka's TLS engine, created from its config; Aiven only accepts TLS clients.
            hints.reflection().registerType(
                    TypeReference.of("org.apache.kafka.common.security.ssl.DefaultSslEngineFactory"),
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS);
        }
    }
}
