#!/usr/bin/env bash
#
# Experiment 07B: RecallForge restarts during a multi-day simulation.
#
#   live    the simulator keeps running and meets the outage
#   paused  the simulator is paused for the outage, so it only meets the lost
#           clocks; this is not a recovery from a live outage
#
# Whether the test passes and whether the simulation completed are separate:
# a safe abort is valid behaviour, but not a recovery. See "Clock recovery
# tests" in the README.

set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib/recovery-common.sh"

MODE=live
START_USER_ID=47000
USER_COUNT=4
DAYS=20
TRIGGER_DAY=3
CATEGORY=Java
SIMULATION_TIMEOUT=900

usage() {
    echo "Usage: $0 [--mode live|paused] [--start-user-id N] [--users N] [--days N]" \
        "[--trigger-day N] [--category NAME] [--timeout SECONDS] [--confirm-restart]" >&2
    exit 2
}

while (($#)); do
    case "$1" in
        --mode) MODE="${2:?}"; shift 2 ;;
        --start-user-id) START_USER_ID="${2:?}"; shift 2 ;;
        --users) USER_COUNT="${2:?}"; shift 2 ;;
        --days) DAYS="${2:?}"; shift 2 ;;
        --trigger-day) TRIGGER_DAY="${2:?}"; shift 2 ;;
        --category) CATEGORY="${2:?}"; shift 2 ;;
        --timeout) SIMULATION_TIMEOUT="${2:?}"; shift 2 ;;
        --confirm-restart) CONFIRMED=true; shift ;;
        *) usage ;;
    esac
done
[[ "$MODE" == live || "$MODE" == paused ]] || usage
require_number --start-user-id "$START_USER_ID"
require_number --users "$USER_COUNT"
require_number --days "$DAYS"
require_number --trigger-day "$TRIGGER_DAY"
require_number --timeout "$SIMULATION_TIMEOUT"
((USER_COUNT >= 1 && TRIGGER_DAY >= 1 && TRIGGER_DAY < DAYS)) ||
    usage_error "Needs at least one user, and a trigger day before the last day"

mapfile -t IDS < <(seq "$START_USER_ID" $((START_USER_ID + USER_COUNT - 1)))
USERS=$(users_sql "${IDS[@]}")

simulation_running() { kill -0 "$SIMULATION_PID" 2>/dev/null; }

wait_for_trigger_day() {
    local deadline=$((SECONDS + SIMULATION_TIMEOUT)) days
    while ((SECONDS < deadline)); do
        simulation_running || inconclusive "The simulation ended before day $TRIGGER_DAY"
        days=$(db <<<"select count(distinct reviewed_at::date) from reviews where user_id in $USERS;")
        ((days < TRIGGER_DAY)) || return 0
        sleep 0.3
    done
    inconclusive "Day $TRIGGER_DAY not reached within $SIMULATION_TIMEOUT s"
}

wait_for_simulation() {
    local deadline=$((SECONDS + SIMULATION_TIMEOUT))
    while simulation_running; do
        ((SECONDS < deadline)) || fail "The simulation didn't end within $SIMULATION_TIMEOUT s"
        sleep 0.5
    done
    wait "$SIMULATION_PID" || true
    SIMULATION_PID=""
}

# Persisted records per user and simulated day.
persisted_days() {
    db <<SQL
select coalesce(json_agg(x order by x.day, x."user"), '[]') from (
  select u.provider_user_id as "user", d.day, sum(d.reviews) as reviews, sum(d.questions) as questions
  from (select user_id, reviewed_at::date as day, 1 as reviews, 0 as questions
          from reviews where user_id in $USERS
        union all
        select user_id, generated_at::date, 0, 1
          from question_generations where user_id in $USERS) d
  join user_accounts u on u.id = d.user_id
  group by 1, 2) x;
SQL
}

# RecallForge never offers a topic twice on one simulated day: every answer
# moves its due date to a later midnight. Its answer endpoint doesn't check
# that, so an answer sent again would be stored as a second row.
topics_repeated_in_a_day() {
    db <<SQL
select count(*) from (
  select 1 from reviews where user_id in $USERS and not is_retry
  group by user_id, topic_id, review_mode, reviewed_at::date having count(*) > 1) x;
SQL
}

backward_steps() {
    db <<SQL
select count(*) from (
  select reviewed_at as at, lag(reviewed_at) over (partition by user_id order by id) as previous
    from reviews where user_id in $USERS
  union all
  select generated_at, lag(generated_at) over (partition by user_id order by id)
    from question_generations where user_id in $USERS) x
where at < previous;
SQL
}

# Each topic's memory score has to follow from its reviews (0.3 old + 0.7 new,
# from 0.6; RecallForge's RepetitionService), and a reviewed topic is due on a
# later day. A review saved without its progress, or the reverse, shows here.
inconsistent_topics() {
    db <<SQL
with ranked as (
  select topic_id, score, reviewed_at,
         count(*) over (partition by topic_id) as n,
         row_number() over (partition by topic_id order by id) as i
  from reviews where user_id in $USERS and not is_retry and review_mode = 'RECALL'
), expected as (
  select topic_id, max(reviewed_at) as latest,
         0.6 * power(0.3::float8, max(n)) + sum(0.7 * score * power(0.3::float8, n - i)) as memory
  from ranked group by topic_id
)
select count(*) from topic_progress p
join topics t on t.id = p.topic_id
left join expected e on e.topic_id = p.topic_id
where t.user_id in $USERS and p.review_mode = 'RECALL'
  and (abs(p.memory_score - coalesce(e.memory, 0.6)) > 0.000001
       or p.next_review_at::date <= e.latest::date);
SQL
}

start_test "07b-restart-$MODE"
RESULT="$WORK_DIR/result.json"
require_environment
require_unused "${IDS[@]}"
confirm_restart
add_detail mode "\"$MODE\""
add_detail population "$(jq -nc --argjson s "$START_USER_ID" --argjson u "$USER_COUNT" --argjson d "$DAYS" \
    --argjson t "$TRIGGER_DAY" '{startUserId: $s, users: $u, days: $d, triggerDay: $t}')"
add_detail simulation '{"outcome": "UNKNOWN", "completed": false}'

log "Starting $USER_COUNT users x $DAYS days"
curl -sS --max-time $((SIMULATION_TIMEOUT * 2 + READY_TIMEOUT)) -o "$RESULT" -w '%{http_code}' \
    -H 'Content-Type: application/json' \
    --data "$(jq -nc --argjson s "$START_USER_ID" --argjson u "$USER_COUNT" --argjson d "$DAYS" --arg c "$CATEGORY" '
        {days: $d, snapshotIntervalDays: 0, population: {userCount: $u, startUserId: $s,
         categories: [$c], categoriesPerUser: 1,
         distribution: {expert: 25, regular: 25, beginner: 25, typical: 25}}}')" \
    "$SIMULATOR_URL/api/simulator/population/run-multi-day" > "$WORK_DIR/status" 2>/dev/null &
SIMULATION_PID=$!

wait_for_trigger_day
simulation_running || inconclusive "The simulation ended before the restart"

if [[ "$MODE" == paused ]]; then
    log "Pausing $SIMULATOR_CONTAINER"
    pause_simulator
    check "The simulator was paused" "$(is_paused && echo true || echo false)" ||
        fail "The simulator can't be paused"
fi

BEFORE=$(history_fingerprint "$USERS")
log "History at the restart: $(jq -c '{reviews: .reviews.count, questions: .questions.count, latest: .reviews.latest}' <<<"$BEFORE")"
restart_recallforge

if [[ "$MODE" == paused ]]; then
    unpause_simulator || fail "The simulator can't be unpaused"
    check "The simulator was unpaused" "$(is_paused && echo false || echo true)" || true
fi

wait_for_simulation
wait_for_simulator_connection
[[ "$(cat "$WORK_DIR/status")" == 200 ]] && jq -e .status "$RESULT" >/dev/null 2>&1 ||
    fail "The simulation returned HTTP $(cat "$WORK_DIR/status")"

# --- What the simulation did

SUMMARY=$(jq -c '{status, abortReason, message, requestedDays, completedDays,
    clockRecoveries: .statistics.clockRecoveries, sessionsAttempted: .statistics.sessionsAttempted,
    failedSessions: .statistics.failedSessions, completedReviews: .statistics.completedReviews,
    affectedDays: [.days[] | select(.failedSessions > 0 or .clockRecoveries > 0)
        | {day, simulatedDate, usersAttempted, failedSessions, clockRecoveries, completedReviews}]}' "$RESULT")

OUTCOME=$(jq -r '
    if .status == "COMPLETED" and .completedDays == .requestedDays
    then (if .clockRecoveries > 0 then "RECOVERED" else "NOT_INTERRUPTED" end)
    elif .status == "ABORTED" and (.abortReason == "INFRASTRUCTURE_FAILURE" or .abortReason == "CLOCK_INCONSISTENT")
    then "SAFE_ABORT"
    else "UNEXPECTED" end' <<<"$SUMMARY")

# "Safe" is only known once the checks below have passed.
add_detail simulation "$(jq -c --arg o "$OUTCOME" '{outcome: $o, completed: ($o == "RECOVERED" or $o == "NOT_INTERRUPTED")} + .' <<<"$SUMMARY")"
log "Simulation: $(jq -r '"\(.status) \(.abortReason // "") after \(.completedDays) of \(.requestedDays) days, \(.clockRecoveries) clock recoveries, \(.failedSessions) failed sessions"' <<<"$SUMMARY")"
[[ "$OUTCOME" != NOT_INTERRUPTED ]] || inconclusive "The simulation completed without meeting the restart"
check "The simulation recovered, or aborted for an appropriate reason" \
    "$([[ "$OUTCOME" == UNEXPECTED ]] && echo false || echo true)" "$OUTCOME" || true

# --- What was persisted

PERSISTED=$(persisted_days)

# A failed session may have saved one answer whose response was lost, or one
# question that was never answered, but not both. Each day has at most that
# many records beyond what the simulator reported.
ACCOUNTING=$(jq -c --argjson persisted "$PERSISTED" '
    ($persisted | group_by(.day) | map({key: .[0].day, value:
        {reviews: (map(.reviews) | add), questions: (map(.questions) | add)}}) | from_entries) as $db
    | (.days | map({key: .simulatedDate, value: .}) | from_entries) as $reported
    | [($db + $reported | keys[]) as $date
       | ($db[$date] // {reviews: 0, questions: 0}) as $d
       | ($reported[$date] // {completedReviews: 0, failedSessions: 0, missing: true}) as $r
       | {date: $date, reported: $r.completedReviews, reviews: $d.reviews, questions: $d.questions,
          failedSessions: $r.failedSessions,
          lostResponses: ($d.reviews - $r.completedReviews),
          unansweredQuestions: ($d.questions - $d.reviews),
          known: ($r.missing | not)}]' "$RESULT")
add_detail accounting "$(jq -c '{
    reviewsWithLostResponse: (map(.lostResponses) | add),
    unansweredQuestions: (map(.unansweredQuestions) | add),
    daysWithDifferences: map(select(.lostResponses != 0 or .unansweredQuestions != 0))}' <<<"$ACCOUNTING")"

check "Every record is on a simulated day of the run" "$(jq 'all(.known)' <<<"$ACCOUNTING")" || true
check "Persisted reviews and questions match the reported ones" "$(jq 'all(
    .lostResponses >= 0 and .unansweredQuestions >= 0
    and .lostResponses + .unansweredQuestions <= .failedSessions)' <<<"$ACCOUNTING")" \
    "$(jq -r '"\(map(.lostResponses) | add) lost responses, \(map(.unansweredQuestions) | add) unanswered questions, \(map(.failedSessions) | add) failed sessions"' <<<"$ACCOUNTING")" || true

# A replayed session shows as a repeated topic, or, as it would be offered new
# topics, as more reviews than the learner profile has in one session.
check_eq "No topic reviewed twice on a simulated day" 0 "$(topics_repeated_in_a_day)" || true
check "No user exceeded one session per simulated day" "$(jq --argjson persisted "$PERSISTED" '
    {EXPERT: 20, REGULAR: 10, BEGINNER: 5, TYPICAL: 10} as $size
    | (.initialization.users | map({key: .user.virtualUserId, value: $size[.user.learnerProfile]}) | from_entries) as $limit
    | $persisted | all($limit[.user] != null and .questions <= $limit[.user])' "$RESULT")" || true
check "No user was attempted twice on a day" \
    "$(jq --argjson users "$USER_COUNT" '.days | (map(.day) | unique | length) == length and all(.usersAttempted <= $users)' "$RESULT")" || true

check_eq "Learning time never moved backwards" 0 "$(backward_steps)" || true
check_eq "History from before the restart unchanged" "$BEFORE" "$(history_fingerprint "$USERS" \
    "$(jq .reviews.maxId <<<"$BEFORE")" "$(jq .questions.maxId <<<"$BEFORE")")" || true
check_eq "Topic progress follows from the persisted reviews" 0 "$(inconsistent_topics)" || true
check_no_paid_ai "$USERS"

# Either still missing, or not before the user's latest record.
CLOCKS='[]'
for id in "${IDS[@]}"; do
    rf_api GET "/api/simulation/time/virtual-user-$id"
    latest=$(db <<<"select coalesce(max(reviewed_at)::text, '') from reviews where user_id in $(users_sql "$id");")
    CLOCKS=$(jq -c --arg user "virtual-user-$id" --arg code "$HTTP_CODE" --arg latest "$latest" \
        --arg time "$([[ "$HTTP_CODE" == 200 ]] && jq -r .simulatedTime <<<"$HTTP_BODY" || true)" \
        '. + [{user: $user, httpStatus: ($code | tonumber), simulatedTime: $time, latestReview: $latest}]' <<<"$CLOCKS")
done
add_detail clocksAfterwards "$CLOCKS"
check "No clock is behind its user's history" "$(jq 'all(.httpStatus == 409
    or (.httpStatus == 200 and (.simulatedTime[0:19] >= (.latestReview | sub(" "; "T"))[0:19])))' <<<"$CLOCKS")" \
    "$(jq -r '"\(map(select(.httpStatus == 409)) | length) missing, \(map(select(.httpStatus == 200)) | length) set"' <<<"$CLOCKS")" || true

if [[ "$(failed_checks)" != 0 ]]; then
    log "Outcome: $OUTCOME, but with failed checks"
elif [[ "$OUTCOME" == RECOVERED ]]; then
    log "Outcome: RECOVERED - the simulation completed all days after restoring its clocks"
    [[ "$MODE" == live ]] || log "The simulator was paused: this shows recovery from lost clocks, not from an outage"
else
    log "Outcome: SAFE_ABORT - the simulation did NOT complete and did NOT recover"
fi
conclude
