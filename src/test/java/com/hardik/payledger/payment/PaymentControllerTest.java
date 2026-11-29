package com.hardik.payledger.payment;

import com.hardik.payledger.idempotency.IdempotencyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentController.class)
class PaymentControllerTest {

    private static final String AUTHORIZE_BODY = """
            {"payerAccountId":"%s","payeeAccountId":"%s","amountMinor":2500,"currency":"INR"}
            """.formatted(UUID.randomUUID(), UUID.randomUUID());

    @Autowired
    private MockMvc mvc;

    @MockBean
    private PaymentService paymentService;

    @MockBean
    private IdempotencyService idempotencyService;

    @MockBean
    private PaymentQueryService paymentQueryService;

    @Test
    void authorizeWithoutIdempotencyKeyIsRejectedBeforeAnythingRuns() throws Exception {
        mvc.perform(post("/api/v1/payments/authorize").contentType(MediaType.APPLICATION_JSON).content(AUTHORIZE_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message", containsString("Idempotency-Key")));

        verifyNoInteractions(idempotencyService, paymentService);
    }

    @Test
    void captureWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/payments/{id}/capture", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("Idempotency-Key")));
    }

    @Test
    void refundWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/payments/{id}/refund", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("Idempotency-Key")));
    }

    @Test
    void reverseWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/payments/{id}/reverse", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("Idempotency-Key")));
    }

    @Test
    void authorizeWithANegativeAmountIsRejected() throws Exception {
        String body = AUTHORIZE_BODY.replace("2500", "-1");

        mvc.perform(post("/api/v1/payments/authorize").header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("amountMinor")));

        verifyNoInteractions(idempotencyService, paymentService);
    }
}
