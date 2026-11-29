package com.hardik.payledger.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/** Read endpoints the web console needs: lists, payment detail with ledger legs, and stats. */
class ReadApiIT extends IntegrationTest {

    @Test
    void paymentsAreListedNewestFirstWithCapturedAndRefundedAmounts() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String captured = capturedPayment(user, merchant, 2_000);
        awaitStatus(captured, "SETTLED");
        String authorizedOnly = authorize(user, merchant, 1_000, key()).getBody().get("transactionId").asText();

        JsonNode list = get("/api/v1/payments?limit=200");

        List<String> ids = ids(list, "transactionId");
        assertThat(ids).contains(captured, authorizedOnly);
        JsonNode capturedRow = find(list, "transactionId", captured);
        assertThat(capturedRow.get("status").asText()).isEqualTo("SETTLED");
        assertThat(capturedRow.get("capturedMinor").asLong()).isEqualTo(2_000);
        assertThat(capturedRow.get("createdAt").asLong()).isPositive();
        // Stable order: newest first, so a refreshed list doesn't reshuffle.
        assertThat(list.get(0).get("createdAt").asLong())
                .isGreaterThanOrEqualTo(list.get(list.size() - 1).get("createdAt").asLong());
        assertThat(ids(get("/api/v1/payments?limit=200"), "transactionId")).isEqualTo(ids);
    }

    @Test
    void limitCapsTheList() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        authorize(user, merchant, 100, key());
        authorize(user, merchant, 100, key());

        JsonNode list = get("/api/v1/payments?limit=1");

        assertThat(list.isArray()).as("response is a JSON array").isTrue();
        assertThat(list.size()).isEqualTo(1);
    }

    @Test
    void paymentDetailShowsEveryStepWithItsBalancedLedgerLegs() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String paymentId = authorize(user, merchant, 3_000, key()).getBody().get("transactionId").asText();
        post("/api/v1/payments/" + paymentId + "/capture", java.util.Map.of("amountMinor", 2_000), key());
        awaitStatus(paymentId, "SETTLED");

        JsonNode detail = get("/api/v1/payments/" + paymentId);

        assertThat(detail.at("/payment/transactionId").asText()).isEqualTo(paymentId);
        assertThat(detail.at("/payment/capturedMinor").asLong()).isEqualTo(2_000);
        JsonNode steps = detail.get("steps");
        assertThat(ids(steps, "type")).containsExactly("AUTHORIZE", "CAPTURE", "REVERSE");

        JsonNode authorizeLegs = steps.get(0).get("legs");
        assertThat(authorizeLegs).hasSize(2);
        assertThat(find(authorizeLegs, "direction", "DEBIT").get("accountKind").asText()).isEqualTo("USER_AVAILABLE");
        assertThat(find(authorizeLegs, "direction", "CREDIT").get("accountKind").asText()).isEqualTo("USER_HELD");
        for (JsonNode step : steps) {
            long net = 0;
            for (JsonNode leg : step.get("legs")) {
                net += ("CREDIT".equals(leg.get("direction").asText()) ? 1 : -1) * leg.get("amountMinor").asLong();
            }
            assertThat(net).as("legs of %s", step.get("type").asText()).isZero();
        }
    }

    @Test
    void unknownPaymentIs404() {
        ResponseEntity<JsonNode> response = http.getForEntity("/api/v1/payments/" + java.util.UUID.randomUUID(), JsonNode.class);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("TRANSACTION_NOT_FOUND");
    }

    @Test
    void accountsAreListedWithUsersAsAvailablePlusHeldPairs() {
        String user = fundedUser(5_000);
        String merchant = merchant();

        JsonNode accounts = get("/api/v1/accounts");

        JsonNode userRow = find(accounts, "id", user);
        assertThat(userRow.get("kind").asText()).isEqualTo("USER_AVAILABLE");
        assertThat(userRow.get("available").asLong()).isEqualTo(5_000);
        assertThat(userRow.get("heldAccountId").asText()).isNotBlank();
        assertThat(find(accounts, "id", merchant).get("kind").asText()).isEqualTo("MERCHANT");
        assertThat(ids(accounts, "kind")).doesNotContain("USER_HELD");
    }

    @Test
    void statsReportTheBooksAsBalancedAndCountPaymentsByStatus() {
        String user = fundedUser(10_000);
        String merchant = merchant();
        String paymentId = capturedPayment(user, merchant, 1_500);
        awaitStatus(paymentId, "SETTLED");

        JsonNode stats = get("/api/v1/stats");

        assertThat(stats.get("systemBalanceMinor").asLong()).isZero();
        assertThat(stats.get("unbalancedTransactions").asLong()).isZero();
        assertThat(stats.at("/paymentsByStatus/SETTLED").asLong()).isPositive();
        assertThat(stats.get("capturedVolumeMinor").asLong()).isGreaterThanOrEqualTo(1_500);
        JsonNode byKind = stats.get("balanceByKind");
        assertThat(byKind.get("EXTERNAL_CLEARING").asLong()).isNegative();
        assertThat(byKind.get("MERCHANT").asLong()).isPositive();
        long sum = 0;
        for (JsonNode v : byKind) {
            sum += v.asLong();
        }
        assertThat(sum).as("balances by kind add up to the system balance").isZero();
    }

    private static List<String> ids(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.get(field).asText()));
        return out;
    }

    private static JsonNode find(JsonNode array, String field, String value) {
        return StreamSupport.stream(array.spliterator(), false)
                .filter(node -> value.equals(node.get(field).asText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no element with " + field + "=" + value));
    }
}
