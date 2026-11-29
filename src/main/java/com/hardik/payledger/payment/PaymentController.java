package com.hardik.payledger.payment;

import com.hardik.payledger.idempotency.IdempotencyService;
import com.hardik.payledger.payment.dto.AuthorizeRequest;
import com.hardik.payledger.payment.dto.CaptureRequest;
import com.hardik.payledger.payment.dto.PaymentDetailResponse;
import com.hardik.payledger.payment.dto.PaymentResponse;
import com.hardik.payledger.payment.dto.RefundRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Tag(name = "Payments", description = "Authorize, capture, refund and reverse. Every call needs an Idempotency-Key "
        + "header: repeating a call with the same key returns the original response instead of moving money again.")
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String KEY_HELP = "Unique per logical request (a UUID works). Send the same value when retrying.";

    private final PaymentService payments;
    private final IdempotencyService idempotency;
    private final PaymentQueryService queries;

    public PaymentController(PaymentService payments, IdempotencyService idempotency, PaymentQueryService queries) {
        this.payments = payments;
        this.idempotency = idempotency;
        this.queries = queries;
    }

    @Operation(summary = "List recent payments", description = "Newest first, with captured and refunded amounts.")
    @GetMapping
    public List<PaymentResponse> list(
            @Parameter(description = "At most this many (1 to 200)") @RequestParam(defaultValue = "50") int limit) {
        return queries.recent(limit);
    }

    @Operation(summary = "Get a payment with every ledger posting it caused")
    @GetMapping("/{id}")
    public PaymentDetailResponse detail(@Parameter(description = "Payment id from authorize") @PathVariable UUID id) {
        return queries.detail(id);
    }

    @Operation(summary = "Authorize a payment",
            description = "Places a hold: the amount leaves the user's available balance and sits in held "
                    + "until it is captured or reversed.")
    @PostMapping("/authorize")
    public ResponseEntity<PaymentResponse> authorize(
            @Parameter(description = KEY_HELP) @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody AuthorizeRequest request) {
        return idempotency.execute(key, "authorize", request, HttpStatus.CREATED, PaymentResponse.class,
                () -> payments.authorize(request, key));
    }

    @Operation(summary = "Capture an authorized payment",
            description = "Moves the held amount to the merchant. Capturing less than authorized releases the rest.")
    @PostMapping("/{id}/capture")
    public ResponseEntity<PaymentResponse> capture(
            @Parameter(description = KEY_HELP) @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Parameter(description = "Payment id from authorize") @PathVariable UUID id,
            @Valid @RequestBody(required = false) CaptureRequest request) {
        Long amount = request == null ? null : request.amountMinor();
        return idempotency.execute(key, "capture", Arrays.asList(id, amount), HttpStatus.OK, PaymentResponse.class,
                () -> payments.capture(id, amount, key));
    }

    @Operation(summary = "Refund a captured payment",
            description = "Returns captured money from the merchant to the user. One refund per payment; it may be partial.")
    @PostMapping("/{id}/refund")
    public ResponseEntity<PaymentResponse> refund(
            @Parameter(description = KEY_HELP) @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Parameter(description = "Payment id from authorize") @PathVariable UUID id,
            @Valid @RequestBody(required = false) RefundRequest request) {
        Long amount = request == null ? null : request.amountMinor();
        return idempotency.execute(key, "refund", Arrays.asList(id, amount), HttpStatus.OK, PaymentResponse.class,
                () -> payments.refund(id, amount, key));
    }

    @Operation(summary = "Reverse (void) an authorization",
            description = "Releases the whole hold back to the user. Only before capture; after capture, refund instead.")
    @PostMapping("/{id}/reverse")
    public ResponseEntity<PaymentResponse> reverse(
            @Parameter(description = KEY_HELP) @RequestHeader(IDEMPOTENCY_KEY) String key,
            @Parameter(description = "Payment id from authorize") @PathVariable UUID id) {
        return idempotency.execute(key, "reverse", List.of(id), HttpStatus.OK, PaymentResponse.class,
                () -> payments.reverse(id, key));
    }
}
