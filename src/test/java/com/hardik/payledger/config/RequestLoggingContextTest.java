package com.hardik.payledger.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLoggingContextTest {

    private final RequestLoggingContext context = new RequestLoggingContext();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void paymentRequestPutsTheKeyAndPaymentIdInTheLogContextThenClearsThem() throws Exception {
        MockHttpServletRequest request = request("/api/v1/payments/abc/capture", "abc");
        request.addHeader("Idempotency-Key", "cap-1");

        context.preHandle(request, response, new Object());
        assertThat(MDC.get("idempotencyKey")).isEqualTo("cap-1");
        assertThat(MDC.get("transactionId")).isEqualTo("abc");

        context.afterCompletion(request, response, new Object(), null);
        assertThat(MDC.get("idempotencyKey")).isNull();
        assertThat(MDC.get("transactionId")).isNull();
    }

    @Test
    void accountIdIsNotMistakenForATransactionId() throws Exception {
        context.preHandle(request("/api/v1/accounts/xyz", "xyz"), response, new Object());

        assertThat(MDC.get("transactionId")).isNull();
    }

    private static MockHttpServletRequest request(String uri, String id) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", id));
        return request;
    }
}
