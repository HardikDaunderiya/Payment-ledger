#!/usr/bin/env bash
# Deploy an image on Render and wait until the live API is running it. CI runs this on main.
#
#   RENDER_DEPLOY_HOOK_URL=... scripts/deploy-render.sh <image> <commit> [api-url]
#
# Render's free plan can take a long time to launch the new container: 7 to 10 minutes on
# 2026-11-30, and once more than 15, at which point Render fails the deploy and keeps the old
# version live. So: call the deploy hook, ask the API's /actuator/info for its commit until it
# reports <commit>, and call the hook again if Render's window has passed. Exits 1 if no attempt
# goes live. Needs curl and jq.
set -euo pipefail

IMAGE="$1"
COMMIT="$2"
API_URL="${3:-https://payledger-api-jazp.onrender.com}"
: "${RENDER_DEPLOY_HOOK_URL:?set RENDER_DEPLOY_HOOK_URL to the service deploy hook}"

ATTEMPTS="${ATTEMPTS:-3}"
# Render gives a new instance 15 minutes to pass its health check; allow one minute more.
WINDOW_SECONDS="${WINDOW_SECONDS:-960}"
POLL_SECONDS="${POLL_SECONDS:-30}"

# What the API reports: the commit, "an image without a commit" or "no answer".
live_commit() {
  local info
  info=$(curl -fsS --max-time 90 "$API_URL/actuator/info" 2>/dev/null) || { echo "no answer"; return; }
  jq -r '.app.commit // "an image without a commit"' <<< "$info" 2>/dev/null || echo "no answer"
}

encoded=$(jq -rn --arg v "$IMAGE" '$v|@uri')
for attempt in $(seq 1 "$ATTEMPTS"); do
  curl -fsS -X POST "${RENDER_DEPLOY_HOOK_URL}&imgURL=${encoded}" > /dev/null
  echo "Attempt $attempt of $ATTEMPTS: Render is deploying $IMAGE"
  deadline=$((SECONDS + WINDOW_SECONDS))
  while (( SECONDS < deadline )); do
    sleep "$POLL_SECONDS"
    live=$(live_commit)
    if [[ "$live" == "$COMMIT" ]]; then
      echo "Render is running $COMMIT"
      exit 0
    fi
    echo "  $(date -u +%T) live: $live"
  done
  echo "Attempt $attempt didn't go live within $((WINDOW_SECONDS / 60)) minutes."
done
echo "::error::Render didn't switch to $COMMIT after $ATTEMPTS attempts"
exit 1
