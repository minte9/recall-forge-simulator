#!/usr/bin/env bash
#
# Experiment 07A: RecallForge loses a virtual user's clock in a restart, and
# the clock is restored by hand. See "Clock recovery tests" in the README.

set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib/recovery-common.sh"

USER_ID=46000
CATEGORY=Java
ADVANCE_DAYS=10
REVIEWS=5

while (($#)); do
    case "$1" in
        --user-id) USER_ID="${2:?}"; shift 2 ;;
        --category) CATEGORY="${2:?}"; shift 2 ;;
        --confirm-restart) CONFIRMED=true; shift ;;
        *) echo "Usage: $0 [--user-id N] [--category NAME] [--confirm-restart]" >&2; exit 2 ;;
    esac
done
require_number --user-id "$USER_ID"

VIRTUAL_USER="virtual-user-$USER_ID"
TIME_PATH="/api/simulation/time/$VIRTUAL_USER"
USERS=$(users_sql "$USER_ID")

epoch() { date -d "$1" +%s.%N; }

# within ACTUAL MIN MAX, in seconds
within() { awk -v x="$1" -v a="$2" -v b="$3" 'BEGIN { print (x >= a && x <= b) ? "true" : "false" }'; }

minus() { awk -v a="$1" -v b="$2" 'BEGIN { printf "%.3f", a - b }'; }

target() { jq -nc --arg t "$1" '{targetTime: $t}'; }

run_reviews() { # COUNT
    sim_api POST "/api/simulator/run/$VIRTUAL_USER" "$(jq -nc --arg c "$CATEGORY" --argjson n "$1" \
        '{category: $c, reviewCount: $n, answerStrategy: "GOOD"}')"
    jq -r '"\(.status) \(.completedReviews)"' <<<"$HTTP_BODY" 2>/dev/null || echo "HTTP $HTTP_CODE"
}

start_test 07a-clock-recovery
require_environment
require_unused "$USER_ID"
confirm_restart
add_detail virtualUser "\"$VIRTUAL_USER\""

log "Preparing $VIRTUAL_USER"
sim_api POST "/api/simulator/initialize/$VIRTUAL_USER" \
    "$(jq -nc --arg c "$CATEGORY" '{categories: [$c]}')"
check_eq "User initialized" 200 "$HTTP_CODE" || fail "No test user"

rf_api POST "$TIME_PATH/advance-to" "$(target "$(date -u -d "+$ADVANCE_DAYS days" +%F)T09:00:00Z")"
check_eq "Clock advanced into the future" 200 "$HTTP_CODE" || fail "The clock can't be advanced"

check_eq "Reviews completed on the simulated date" "COMPLETED $REVIEWS" "$(run_reviews "$REVIEWS")" ||
    fail "No learning history"

rf_api GET "$TIME_PATH"
check_eq "Clock captured" 200 "$HTTP_CODE" || fail "The clock can't be read"
CAPTURED=$(jq -r .simulatedTime <<<"$HTTP_BODY")
HISTORY=$(history_fingerprint "$USERS")
PROGRESS=$(progress_fingerprint "$USERS")
check_eq "History persisted" "$REVIEWS reviews, $REVIEWS questions" \
    "$(jq -r '"\(.reviews.count) reviews, \(.questions.count) questions"' <<<"$HISTORY")" ||
    fail "The database doesn't have the expected history"

# Records have no zone; they are in the clock's.
ZONE=$(sed -E 's/.*(Z|[+-][0-9]{2}:[0-9]{2})$/\1/' <<<"$CAPTURED")
LATEST=$(jq -r '[.reviews.latest, .questions.latest] | max' <<<"$HISTORY")
check "The history is dated in the future" \
    "$(within "$(minus "$(epoch "$LATEST$ZONE")" "$(date +%s.%N)")" 86400 1e12)" "latest $LATEST" ||
    fail "Without future records a lost clock can't be detected"
TOO_EARLY="$(date -u -d "@$(minus "$(epoch "$LATEST$ZONE")" 1)" +%FT%T.%3NZ)"

require_no_population
restart_recallforge
wait_for_simulator_connection

rf_api GET "$TIME_PATH"
check_eq "Reading the lost clock is refused" 409 "$HTTP_CODE" || true
check "The refusal says the clock was lost" \
    "$([[ "$HTTP_BODY" == *"was lost"* ]] && echo true || echo false)" || true
rf_api POST "$TIME_PATH/advance-by" '{"duration":"PT1H"}'
check_eq "Relative advancement is refused" 409 "$HTTP_CODE" || true
rf_api POST "$TIME_PATH/advance-to" "$(target "$TOO_EARLY")"
check_eq "Restoring to before the latest record is refused" 409 "$HTTP_CODE" || true
rf_api GET "$TIME_PATH"
check_eq "The refused restore left the clock missing" 409 "$HTTP_CODE" || true

BEFORE_RESTORE=$(date +%s.%N)
rf_api POST "$TIME_PATH/advance-to" "$(target "$CAPTURED")"
check_eq "Restoring to the captured time is accepted" 200 "$HTTP_CODE" || fail "The clock can't be restored"
RESTORED=$(jq -r .simulatedTime <<<"$HTTP_BODY")
DRIFT=$(minus "$(epoch "$RESTORED")" "$(epoch "$CAPTURED")")
check "The restored clock is at the captured time" "$(within "$DRIFT" -0.001 0.001)" "off by $DRIFT s" || true

rf_api GET "$TIME_PATH"
check_eq "The restored clock can be read" 200 "$HTTP_CODE" || true
TICKED=$(minus "$(epoch "$(jq -r .simulatedTime <<<"$HTTP_BODY")")" "$(epoch "$CAPTURED")")
ELAPSED=$(minus "$(date +%s.%N)" "$BEFORE_RESTORE")
check "The restored clock ticks in real time" "$(within "$TICKED" 0 "$ELAPSED")" \
    "$TICKED s of at most $ELAPSED s" || true

check_eq "Review and question history unchanged by recovery" "$HISTORY" "$(history_fingerprint "$USERS")" || true
check_eq "Topic progress unchanged by recovery" "$PROGRESS" "$(progress_fingerprint "$USERS")" || true

check_eq "Learning continues" "COMPLETED 1" "$(run_reviews 1)" || true
AFTER=$(history_fingerprint "$USERS")
check_eq "One review and one question were added" "$((REVIEWS + 1)) reviews, $((REVIEWS + 1)) questions" \
    "$(jq -r '"\(.reviews.count) reviews, \(.questions.count) questions"' <<<"$AFTER")" || true
check "The new records are dated after the old ones" \
    "$(jq -n --argjson a "$HISTORY" --argjson b "$AFTER" \
        '([$a.reviews.latest, $a.questions.latest] | max) as $old
         | $b.reviews.latest >= $old and $b.questions.latest >= $old')" || true
check_eq "The earlier history is still unchanged" "$HISTORY" "$(history_fingerprint "$USERS" \
    "$(jq .reviews.maxId <<<"$HISTORY")" "$(jq .questions.maxId <<<"$HISTORY")")" || true
check_no_paid_ai "$USERS"

add_detail clock "$(jq -nc --arg c "$CAPTURED" --arg l "$LATEST" --arg e "$TOO_EARLY" --arg r "$RESTORED" \
    '{captured: $c, latestRecord: $l, refusedTarget: $e, restored: $r}')"
add_detail history "$(jq -nc --argjson b "$HISTORY" --argjson a "$AFTER" '{beforeRestart: $b, afterNextReview: $a}')"
conclude
