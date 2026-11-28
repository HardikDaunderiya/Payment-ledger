package com.hardik.payledger.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

/**
 * Puts {@code idempotencyKey} and {@code transactionId} into the logging MDC for
 * the duration of an API request, so every log line (including error-handler
 * lines) says which payment and request it belongs to. Authorize adds the
 * transactionId itself once the payment exists.
 */
public class RequestLoggingContext implements HandlerInterceptor {

    static final String IDEMPOTENCY_KEY = "idempotencyKey";
    static final String TRANSACTION_ID = "transactionId";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String key = request.getHeader("Idempotency-Key");
        if (key != null && !key.isBlank()) {
            MDC.put(IDEMPOTENCY_KEY, key);
        }
        String uri = request.getRequestURI();
        if (uri.startsWith("/api/v1/payments/") || uri.startsWith("/api/v1/transactions/")) {
            @SuppressWarnings("unchecked")
            Map<String, String> pathVariables =
                    (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            if (pathVariables != null && pathVariables.get("id") != null) {
                MDC.put(TRANSACTION_ID, pathVariables.get("id"));
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        MDC.remove(IDEMPOTENCY_KEY);
        MDC.remove(TRANSACTION_ID);
    }
}
