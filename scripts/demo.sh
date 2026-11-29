#!/usr/bin/env bash
# PayLedger demo: the PRD's demo script, end to end, against a running instance.
#
#   scripts/demo.sh [base-url]        default: http://localhost:8081
#
# Needs curl and jq. Safe to re-run: every run creates its own accounts.
# Leaves the stub issuer healthy and the circuit breaker reset when it finishes.
set -euo pipefail

BASE="${1:-${PAYLEDGER_URL:-http://localhost:8081}}"
API="$BASE/api/v1"
RUN="$(date +%s)-$RANDOM"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

step() { printf '\n\033[1m%s\033[0m\n' "$*"; }
say()  { printf '   %s\n' "$*"; }
inr()  { printf '₹%d.%02d' $(( $1 / 100 )) $(( $1 % 100 )); }

# post PATH JSON [IDEMPOTENCY-KEY] -> response body; headers saved to $TMP/headers
post() {
  local args=(-sS -X POST "$API$1" -H 'Content-Type: application/json' -D "$TMP/headers")
  [[ -n "${2:-}" ]] && args+=(-d "$2")
  [[ -n "${3:-}" ]] && args+=(-H "Idempotency-Key: $3")
  curl "${args[@]}"
}
put()      { curl -sS -X PUT "$API$1" -H 'Content-Type: application/json' -d "$2"; }
balances() { curl -sS "$API/accounts/$1" | jq -r '"available \(.available)  held \(.held)"'; }
status()   { curl -sS "$API/transactions/$1" | jq -r .status; }
metric()   { curl -sS "$BASE/actuator/prometheus" | awk -v p="$1" 'index($0, p) == 1 { s += $NF } END { print s + 0 }'; }

wait_for_status() { # id status
  for _ in $(seq 1 120); do [[ "$(status "$1")" == "$2" ]] && return 0; sleep 0.25; done
  echo "timed out waiting for $1 to become $2 (is $(status "$1"))" >&2; return 1
}

healthy_issuer() {
  put /demo/issuer '{"latencyMs":50,"failureRate":0.0}' > /dev/null
  curl -sS -X POST "$API/demo/issuer/breaker/reset" > /dev/null
}

curl -sSf "$BASE/actuator/health" > /dev/null || { echo "PayLedger is not reachable at $BASE" >&2; exit 1; }
healthy_issuer
trap 'healthy_issuer 2>/dev/null || true; rm -rf "$TMP"' EXIT

step "1. Create a merchant and a user; fund the user with $(inr 100000)"
MERCHANT=$(post /accounts '{"ownerRef":"demo-merchant-'"$RUN"'","kind":"MERCHANT","currency":"INR"}' | jq -r .id)
USER=$(post /accounts '{"ownerRef":"demo-user-'"$RUN"'","kind":"USER_AVAILABLE","currency":"INR"}' | jq -r .id)
post "/accounts/$USER/fund" '{"amountMinor":100000}' > /dev/null
say "merchant $MERCHANT"
say "user     $USER  ->  $(balances "$USER")"

step "2. Authorize $(inr 25000): the amount moves from available to held"
KEY="authorize-$RUN"
BODY='{"payerAccountId":"'"$USER"'","payeeAccountId":"'"$MERCHANT"'","amountMinor":25000,"currency":"INR"}'
PAYMENT=$(post /payments/authorize "$BODY" "$KEY" | jq -r .transactionId)
say "payment $PAYMENT is $(status "$PAYMENT")"
say "user -> $(balances "$USER")"

step "3. Retry the same authorize with the same Idempotency-Key"
REPLAY=$(post /payments/authorize "$BODY" "$KEY" | jq -r .transactionId)
say "same payment back: $REPLAY  ($(grep -i '^Idempotent-Replayed' "$TMP/headers" | tr -d '\r'))"
say "user -> $(balances "$USER")   (unchanged: no second hold)"

step "4. Capture: money goes to the merchant, settlement happens asynchronously via Kafka"
post "/payments/$PAYMENT/capture" "" "capture-$RUN" | jq -r '"payment is \(.status)"' | sed 's/^/   /'
wait_for_status "$PAYMENT" SETTLED
say "payment is SETTLED (outbox -> Kafka -> settlement consumer -> stub issuer)"
say "merchant balance $(curl -sS "$API/accounts/$MERCHANT" | jq .balanceMinor)"

step "5. Fire 20 authorizations of $(inr 1000) at once against a $(inr 10000) balance"
RACER=$(post /accounts '{"ownerRef":"demo-racer-'"$RUN"'","kind":"USER_AVAILABLE","currency":"INR"}' | jq -r .id)
post "/accounts/$RACER/fund" '{"amountMinor":10000}' > /dev/null
RACE='{"payerAccountId":"'"$RACER"'","payeeAccountId":"'"$MERCHANT"'","amountMinor":1000,"currency":"INR"}'
for i in $(seq 1 20); do
  curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$API/payments/authorize" -H 'Content-Type: application/json' \
       -H "Idempotency-Key: race-$RUN-$i" -d "$RACE" > "$TMP/race-$i" &
done
wait
say "results: $(cat "$TMP"/race-* | sort | uniq -c | awk '{printf "%s x HTTP %s  ", $1, $2}')"
say "user -> $(balances "$RACER")   (never below zero; held == 1000 x successes)"

step "6. Make the issuer fail every call"
put /demo/issuer '{"latencyMs":50,"failureRate":1.0}' > /dev/null
curl -sS -X POST "$API/demo/issuer/breaker/reset" > /dev/null
DLQ_BEFORE=$(metric 'payledger_settlement_total{result="dlq"')
FAILING=$(post /payments/authorize "${BODY/25000/1000}" "fail-a-$RUN" | jq -r .transactionId)
post "/payments/$FAILING/capture" "" "fail-c-$RUN" > /dev/null
for _ in $(seq 1 120); do
  [[ "$(metric 'payledger_settlement_total{result="dlq"')" != "$DLQ_BEFORE" ]] && break; sleep 0.25
done
say "payment $FAILING: 3 tries in-process x 3 Kafka deliveries, then dead-lettered to payledger.transactions.DLT"
say "it stays $(status "$FAILING"); the original event is kept on the DLT for replay"
PARKED=$(post /payments/authorize "${BODY/25000/1000}" "fail-b-$RUN" | jq -r .transactionId)
post "/payments/$PARKED/capture" "" "fail-d-$RUN" > /dev/null
wait_for_status "$PARKED" PENDING_SETTLEMENT
say "next payment: the circuit breaker is now $(curl -sS "$API/demo/issuer" | jq -r .breakerState); issuer not called"
say "payment $PARKED parked in PENDING_SETTLEMENT"
healthy_issuer
say "issuer restored and breaker reset"

step "7. Metrics at $BASE/actuator/prometheus"
curl -sS "$BASE/actuator/prometheus" \
  | grep -E '^(payledger_payments_total|payledger_settlement_total|payledger_issuer_settle_seconds_count)' \
  | sed 's/^/   /'
printf '\nDone. Swagger UI: %s/swagger-ui.html\n' "$BASE"
