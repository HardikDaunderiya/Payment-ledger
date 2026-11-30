package com.hardik.payledger.it;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Actuator endpoints the hosted deploy relies on. */
class ActuatorIT extends IntegrationTest {

    /** CI waits for the deployed API to report its commit here; images built by CI set APP_COMMIT. */
    @Test
    void infoReportsTheCommitTheAppWasBuiltFrom() {
        assertThat(get("/actuator/info").path("app").path("commit").asText()).isEqualTo("local");
    }
}
