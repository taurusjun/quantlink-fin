#!/usr/bin/env bash
# SimVenue on real quotes, for paper trading the vol_reversion strategy on a
# host without CTP (pc117): docs/runbooks/volrev-paper-pc117.md.
#
# It logs in to the quote service itself (QF_MD_URL/USER/PWD; the contracts of
# each QF_SIM_VENUE_UNDERLYINGS chain from the quote cache QF_REDIS_HOST) and
# fills an order in full at its own price once it reaches the opposite best
# price, sizes ignored: the replay's rule. It sends nothing to any exchange.
# Venue, account and agent are the SimVenue ones (AGENTS.md).
#
# Usage: run-sim-venue-paper.sh <env file>     (the pc117 panel.env)
set -euo pipefail

# Git Bash on Windows: the Windows form of the path (D:/...), which java understands in -cp
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && { pwd -W 2>/dev/null || pwd; })"
: "${QF_DEPLOY_ENV:?QF_DEPLOY_ENV is required}"
# shellcheck source=deploy/qf-env.sh
source "$ROOT/deploy/qf-env.sh"
REQUESTED_DEPLOY_ENV="$QF_DEPLOY_ENV"
qf_env_init "$REQUESTED_DEPLOY_ENV"

ENV_FILE="${1:-${QF_CONFIG_ROOT}/panel.env}"
if [[ ! -r "$ENV_FILE" ]]; then
  echo "missing env file: $ENV_FILE" >&2
  exit 2
fi
set -a; source "$ENV_FILE"; set +a
if [[ "${QF_DEPLOY_ENV:-}" != "$REQUESTED_DEPLOY_ENV" ]]; then
  echo "env file changes QF_DEPLOY_ENV from $REQUESTED_DEPLOY_ENV to ${QF_DEPLOY_ENV:-<missing>}" >&2
  exit 2
fi
qf_env_init "$REQUESTED_DEPLOY_ENV"
qf_env_init "$REQUESTED_DEPLOY_ENV"
: "${QF_AERON_DIR:?QF_AERON_DIR is required: the driver of deploy/run-aeron-driver.sh}"
: "${QF_REDIS_HOST:?QF_REDIS_HOST is required}"
: "${QF_MD_URL:?QF_MD_URL is required}"
: "${QF_SIM_VENUE_UNDERLYINGS:?QF_SIM_VENUE_UNDERLYINGS is required, e.g. ag2702,au2702,al2702}"
: "${QF_SIM_VENUE_STATE_DIR:?QF_SIM_VENUE_STATE_DIR is required: positions and cash live there}"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA="${JAVA:-java}"
# Aeron/Agrona need these on Java 17+ (the Gradle start scripts pass the same)
AERON_JVM=(--add-opens java.base/jdk.internal.misc=ALL-UNNAMED --add-exports java.base/jdk.internal.misc=ALL-UNNAMED
           --add-opens java.base/sun.nio.ch=ALL-UNNAMED --add-exports java.base/sun.nio.ch=ALL-UNNAMED)
LIBS="${QF_SIM_VENUE_LIBS:-$ROOT/backend/sim-venue/build/install/sim-venue/lib/*}"

ARGS=(--aeron-dir "$QF_AERON_DIR" --venue-id SIMVENUE --account SIMVENUE-001 --agent-id agent-simvenue-01
      --quotes quote-service --match cross
      --snapshot-file "$QF_SIM_VENUE_STATE_DIR/sim-venue-snapshot.json"
      --journal-file "$QF_SIM_VENUE_STATE_DIR/sim-venue-journal.jsonl"
      --health-file "$QF_SIM_VENUE_STATE_DIR/sim-venue-health.json")
IFS=',' read -r -a CHAINS <<< "$QF_SIM_VENUE_UNDERLYINGS"
for chain in "${CHAINS[@]}"; do
  chain="${chain// /}"
  [[ -n "$chain" ]] && ARGS+=(--underlying "$chain")
done

exec "$JAVA" "${AERON_JVM[@]}" -cp "$LIBS" com.quantlink.fin.venue.SimVenueMain "${ARGS[@]}"
