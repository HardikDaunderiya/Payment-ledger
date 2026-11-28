package com.hardik.payledger.settlement;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = IssuerStubController.class)
class IssuerStubControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private StubIssuerClient issuer;

    @MockBean
    private IssuerGateway gateway;

    @Test
    void switchesTheStubToAlwaysFail() throws Exception {
        when(issuer.latencyMs()).thenReturn(50L);
        when(issuer.failureRate()).thenReturn(1.0);
        when(gateway.breakerState()).thenReturn(CircuitBreaker.State.CLOSED);

        mvc.perform(put("/api/v1/demo/issuer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latencyMs\":50,\"failureRate\":1.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failureRate").value(1.0))
                .andExpect(jsonPath("$.breakerState").value("CLOSED"));

        verify(issuer).configure(50L, 1.0);
    }

    @Test
    void resetClosesTheBreakerAndClearsItsHistory() throws Exception {
        when(gateway.breakerState()).thenReturn(CircuitBreaker.State.CLOSED);

        mvc.perform(post("/api/v1/demo/issuer/breaker/reset"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breakerState").value("CLOSED"));

        verify(gateway).resetBreaker();
    }

    @Test
    void rejectsAFailureRateAboveOne() throws Exception {
        mvc.perform(put("/api/v1/demo/issuer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latencyMs\":50,\"failureRate\":1.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));

        verify(issuer, never()).configure(anyLong(), anyDouble());
    }
}
