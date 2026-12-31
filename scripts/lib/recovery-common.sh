# Shared by the clock recovery tests; source it, don't run it.
#
# The simulation secret never reaches this machine's shell: requests that need
# it run inside the RecallForge container, which already has it. Database
# access is read-only.

# Decimal points in calculations, whatever the machine's language.
export LC_ALL=C

APP_CONTAINER="${APP_CONTAINER:-recallforge-app}"
DB_CONTAINER="${DB_CONTAINER:-recallforge-postgres}"
SIMULATOR_CONTAINER="${SIMULATOR_CONTAINER:-recallforge-simulator}"
READY_TIMEOUT="${READY_TIMEOUT:-180}"
REPORT_DIR="${REPORT_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/reports/recovery}"

CONFIRMED=false
VALIDATION=ERROR
STOP_REASON=""
WORK_DIR=""
REPORT_DETAILS='{}'
RESTART='null'
SIMULATION_PID=""
PAUSE_MARKER=""

log() { printf '%s  %s\n' "$(date +%H:%M:%S)" "$*"; }

now_ms() { date +%s%3N; }

usage_error() { echo "Error: $*" >&2; exit 2; }

require_number() {
    [[ "$2" =~ ^[0-9]+$ ]] || usage_error "$1 must be a number"
}

# --- Checks and report ------------------------------------------------------

# check NAME true|false [DETAIL]
check() {
    local verdict=FAIL
    [[ "$2" == true ]] && verdict=PASS
    printf '%s  [%s] %s%s\n' "$(date +%H:%M:%S)" "$verdict" "$1" "${3:+ ($3)}"
    jq -nc --arg name "$1" --argjson passed "$([[ $verdict == PASS ]] && echo true || echo false)" \
        --arg detail "${3:-}" '{name: $name, passed: $passed, detail: $detail}' \
        >> "$WORK_DIR/checks.jsonl"
    [[ $verdict == PASS ]]
}

# check_eq NAME EXPECTED ACTUAL
check_eq() {
    if [[ "$2" == "$3" ]]; then
        # Fingerprints are only worth showing when they differ.
        if [[ "$3" == "{"* ]]; then check "$1" true; else check "$1" true "$3"; fi
        return
    fi
    check "$1" false "expected $2, got $3"
}

# The test can't go on.
fail() { STOP_REASON="$*"; VALIDATION=FAILED; log "FAIL: $*"; exit 1; }

# The test didn't exercise what it is meant to.
inconclusive() { STOP_REASON="$*"; VALIDATION=INCONCLUSIVE; log "INCONCLUSIVE: $*"; exit 2; }

add_detail() { # KEY JSON
    REPORT_DETAILS=$(jq -c --arg key "$1" --argjson value "$2" '.[$key] = $value' <<<"$REPORT_DETAILS")
}

failed_checks() { jq -s '[.[] | select(.passed | not)] | length' "$WORK_DIR/checks.jsonl"; }

# FAILED if any check failed, else PASSED.
conclude() {
    if [[ "$(failed_checks)" == 0 ]]; then
        VALIDATION=PASSED
        exit 0
    fi
    VALIDATION=FAILED
    STOP_REASON="One or more checks failed"
    exit 1
}

write_report() {
    mkdir -p "$REPORT_DIR"
    local file
    file="$REPORT_DIR/$EXPERIMENT-$(date -u +%Y%m%dT%H%M%SZ).json"
    jq -s --arg experiment "$EXPERIMENT" --arg validation "$VALIDATION" \
        --arg reason "$STOP_REASON" --arg startedAt "$STARTED_AT" \
        --arg finishedAt "$(date -u +%FT%TZ)" \
        --argjson restart "$RESTART" --argjson details "$REPORT_DETAILS" '
        {experiment: $experiment, validation: $validation,
         reason: (if $reason == "" then null else $reason end),
         startedAt: $startedAt, finishedAt: $finishedAt,
         restart: $restart} + $details + {
         checksPassed: (map(select(.passed)) | length),
         checksFailed: (map(select(.passed | not)) | length),
         checks: .}' "$WORK_DIR/checks.jsonl" > "$file"
    log "Validation: $VALIDATION${STOP_REASON:+ - $STOP_REASON}"
    log "Report: $file"
}

# --- Cleanup ----------------------------------------------------------------

is_paused() {
    [[ "$(timeout 20 docker inspect -f '{{.State.Paused}}' "$SIMULATOR_CONTAINER" 2>/dev/null)" == true ]]
}

pause_simulator() {
    PAUSE_MARKER="$WORK_DIR/paused"
    : > "$PAUSE_MARKER"

    # Traps don't run on SIGKILL, so a separate process watches this one.
    setsid bash -c '
        while kill -0 "$1" 2>/dev/null && [[ -e "$2" ]]; do sleep 1; done
        [[ -e "$2" ]] && docker unpause "$3"
        rm -f "$2"
    ' watchdog "$$" "$PAUSE_MARKER" "$SIMULATOR_CONTAINER" >/dev/null 2>&1 </dev/null &

    timeout 30 docker pause "$SIMULATOR_CONTAINER" >/dev/null
}

unpause_simulator() {
    [[ -n "$PAUSE_MARKER" ]] || return 0
    local attempt
    for attempt in 1 2 3 4 5; do
        if ! is_paused; then
            rm -f "$PAUSE_MARKER"
            PAUSE_MARKER=""
            return 0
        fi
        timeout 30 docker unpause "$SIMULATOR_CONTAINER" >/dev/null 2>&1 || sleep 1
    done
    log "WARNING: could not unpause, run: docker unpause $SIMULATOR_CONTAINER"
    return 1
}

cleanup() {
    local code=$?
    trap - EXIT
    trap '' INT TERM HUP
    set +e
    if ! unpause_simulator; then
        code=1
        VALIDATION=ERROR
        STOP_REASON="The simulator is still paused"
    fi
    if [[ -n "$SIMULATION_PID" ]] && kill -0 "$SIMULATION_PID" 2>/dev/null; then
        kill "$SIMULATION_PID" 2>/dev/null
        log "WARNING: the simulation may still be running in $SIMULATOR_CONTAINER"
    fi
    [[ "$VALIDATION" == ERROR && -z "$STOP_REASON" ]] && STOP_REASON="Stopped unexpectedly (exit $code)"
    write_report
    # On a failed unpause the watchdog still needs its marker.
    [[ -n "$PAUSE_MARKER" ]] || rm -rf "$WORK_DIR"
    exit "$code"
}

start_test() { # NAME
    EXPERIMENT="$1"
    STARTED_AT=$(date -u +%FT%TZ)
    WORK_DIR=$(mktemp -d)
    : > "$WORK_DIR/checks.jsonl"
    trap cleanup EXIT
    trap 'STOP_REASON="Interrupted"; exit 130' INT
    trap 'STOP_REASON="Terminated"; exit 143' TERM HUP
}

# --- Requests ---------------------------------------------------------------

split_response() { HTTP_CODE="${1##*$'\n'}"; HTTP_BODY="${1%$'\n'*}"; }

# rf_api METHOD PATH [JSON]: with the simulation secret, sets HTTP_CODE and
# HTTP_BODY. printf is a shell builtin and curl reads the header from stdin,
# so the secret is in no process's arguments.
rf_api() {
    local response
    response=$(timeout 40 docker exec "$APP_CONTAINER" sh -c '
        printf "X-Simulation-Secret: %s\n" "$APP_SIMULATION_SECRET" |
        curl -sS --max-time 30 -w "\n%{http_code}" -H @- \
            -H "Content-Type: application/json" \
            -X "$1" ${3:+--data "$3"} "http://localhost:9090$2"
    ' sh "$1" "$2" "${3:-}" 2>/dev/null) || response=$'\n000'
    split_response "$response"
}

# sim_api METHOD PATH [JSON]
sim_api() {
    local response
    response=$(curl -sS --max-time 120 -w '\n%{http_code}' \
        -H 'Content-Type: application/json' -X "$1" ${3:+--data "$3"} \
        "$SIMULATOR_URL$2" 2>/dev/null) || response=$'\n000'
    split_response "$response"
}

login_status() {
    curl -s -o /dev/null --max-time 5 -w '%{http_code}' "$RECALLFORGE_URL/login" || true
}

# One read-only query from stdin.
db() {
    timeout 60 docker exec -i "$DB_CONTAINER" sh -c '
        PGOPTIONS="-c default_transaction_read_only=on" \
        psql -X -q -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
}

# users_sql ID...: a subquery for the accounts of these numeric IDs.
users_sql() {
    local list
    list=$(printf "'virtual-user-%s'," "$@")
    echo "(select id from user_accounts where provider = 'simulator' and provider_user_id in (${list%,}))"
}

# history_fingerprint USERS_SQL [MAX_REVIEW_ID MAX_QUESTION_ID]
history_fingerprint() {
    db <<SQL
select json_build_object(
  'reviews', (select json_build_object('count', count(*), 'maxId', coalesce(max(id), 0),
      'latest', max(reviewed_at), 'md5', md5(coalesce(string_agg(r::text, '|' order by id), '')))
    from reviews r where user_id in $1 and id <= ${2:-9223372036854775807}),
  'questions', (select json_build_object('count', count(*), 'maxId', coalesce(max(id), 0),
      'latest', max(generated_at), 'md5', md5(coalesce(string_agg(q::text, '|' order by id), '')))
    from question_generations q where user_id in $1 and id <= ${3:-9223372036854775807}));
SQL
}

progress_fingerprint() { # USERS_SQL
    db <<SQL
select json_build_object('count', count(*), 'md5', md5(coalesce(string_agg(p::text, '|' order by p.id), '')))
from topic_progress p join topics t on t.id = p.topic_id where t.user_id in $1;
SQL
}

check_no_paid_ai() { # USERS_SQL
    local usage
    usage=$(db <<SQL
select (select count(*) from ai_usage where user_id in $1) || ' usage rows, ' ||
       (select coalesce(sum(total_tokens), 0) from reviews where user_id in $1) || ' review tokens';
SQL
)
    check_eq "No paid AI usage" "0 usage rows, 0 review tokens" "$usage" || true
}

# --- Preconditions and restart ----------------------------------------------

container_env() { timeout 20 docker exec "$APP_CONTAINER" printenv "$1" || true; }

started_at() { timeout 20 docker inspect -f '{{.State.StartedAt}}' "$1"; }

local_url() { # CONTAINER PORT
    local port
    port=$(docker port "$1" "$2/tcp" 2>/dev/null | head -n 1)
    [[ -n "$port" ]] && echo "http://127.0.0.1:${port##*:}"
}

require_environment() {
    local tool container endpoint
    for tool in docker curl jq timeout setsid; do
        command -v "$tool" >/dev/null || inconclusive "$tool is not installed"
    done

    # The containers have to be this machine's, never a remote host's.
    endpoint="${DOCKER_HOST:-$(docker context inspect -f '{{.Endpoints.docker.Host}}' 2>/dev/null || true)}"
    [[ -z "$endpoint" || "$endpoint" == unix://* ]] ||
        inconclusive "Docker must be local, not $endpoint"

    for container in "$APP_CONTAINER" "$DB_CONTAINER" "$SIMULATOR_CONTAINER"; do
        [[ "$(docker inspect -f '{{.State.Status}}' "$container" 2>/dev/null)" == running ]] ||
            inconclusive "$container is not running"
    done

    # Taken from the containers, so a tunnel to another host can't be hit.
    RECALLFORGE_URL=$(local_url "$APP_CONTAINER" 9090) ||
        inconclusive "$APP_CONTAINER doesn't publish port 9090"
    SIMULATOR_URL=$(local_url "$SIMULATOR_CONTAINER" 9191) ||
        inconclusive "$SIMULATOR_CONTAINER doesn't publish port 9191"

    [[ "$(container_env APP_SIMULATION_ENABLED)" == true ]] ||
        inconclusive "The simulation API is not enabled"
    [[ "$(container_env APP_SIMULATION_MOCK_AI)" == true ]] ||
        inconclusive "Mock AI is not enabled"
    [[ "$(login_status)" == 200 ]] || inconclusive "RecallForge is not ready"

    sim_api GET /api/simulator/connection
    [[ "$HTTP_CODE" == 200 ]] || inconclusive "The simulator can't reach RecallForge"
    require_no_population
}

require_no_population() {
    sim_api GET /api/simulator/population/status
    [[ "$HTTP_CODE" == 200 && "$(jq -r .running <<<"$HTTP_BODY")" == false ]] ||
        inconclusive "A population simulation is already running"
}

require_unused() { # ID...
    local id
    for id in "$@"; do
        [[ "$id" =~ ^[0-9]{4,10}$ ]] || inconclusive "User IDs need 4 to 10 digits: $id"
    done
    [[ "$(db <<<"select count(*) from user_accounts where id in $(users_sql "$@");")" == 0 ]] ||
        inconclusive "Some of the user IDs are already used: $*"
}

confirm_restart() {
    cat <<WARNING

WARNING: this restarts $APP_CONTAINER on $(hostname).
Every virtual user's in-memory clock is lost, not only the test users', and
signed-in users are logged out. PostgreSQL is not restarted.

WARNING
    [[ "$CONFIRMED" == true ]] && return 0
    [[ -t 0 ]] || inconclusive "Restart not confirmed; use --confirm-restart"
    local answer
    read -rp "Type $APP_CONTAINER to continue: " answer
    [[ "$answer" == "$APP_CONTAINER" ]] || inconclusive "Restart not confirmed"
}

# Restarts RecallForge and polls until the new process answers. The old one
# may keep serving for a while after the command.
restart_recallforge() {
    local before db_before simulator_before began deadline restart_pid
    local down_ms=null ready_ms="" code
    before=$(started_at "$APP_CONTAINER")
    db_before=$(started_at "$DB_CONTAINER")
    simulator_before=$(started_at "$SIMULATOR_CONTAINER")

    log "Restarting $APP_CONTAINER"
    began=$(now_ms)
    deadline=$((SECONDS + READY_TIMEOUT))
    timeout "$READY_TIMEOUT" docker restart "$APP_CONTAINER" >/dev/null 2>&1 &
    restart_pid=$!

    while ((SECONDS < deadline)); do
        code=$(login_status)
        if [[ "$code" != 200 ]]; then
            [[ "$down_ms" != null ]] || down_ms=$(($(now_ms) - began))
        elif [[ "$(started_at "$APP_CONTAINER")" != "$before" ]]; then
            ready_ms=$(($(now_ms) - began))
            break
        fi
        sleep 0.2
    done

    wait "$restart_pid" || fail "docker restart failed"
    [[ -n "$ready_ms" ]] || fail "RecallForge not ready within $READY_TIMEOUT s"

    RESTART=$(jq -nc --arg before "$before" --arg after "$(started_at "$APP_CONTAINER")" \
        --argjson down "$down_ms" --argjson ready "$ready_ms" \
        '{container: "'"$APP_CONTAINER"'", startedAtBefore: $before, startedAtAfter: $after,
          unavailableAfterMs: $down, readyAfterMs: $ready}')
    log "Unavailable after ${down_ms} ms, ready after ${ready_ms} ms"

    check "RecallForge was restarted" true || true
    check_eq "PostgreSQL was not restarted" "$db_before" "$(started_at "$DB_CONTAINER")" || true
    check_eq "The simulator was not restarted" "$simulator_before" "$(started_at "$SIMULATOR_CONTAINER")" || true
}

wait_for_simulator_connection() {
    local deadline=$((SECONDS + READY_TIMEOUT))
    while ((SECONDS < deadline)); do
        sim_api GET /api/simulator/connection
        if [[ "$HTTP_CODE" == 200 && "$(jq -r .recallforgeStatus <<<"$HTTP_BODY")" == 200 ]]; then
            check "The simulator reaches RecallForge again" true || true
            return
        fi
        sleep 0.5
    done
    fail "The simulator can't reach RecallForge after $READY_TIMEOUT s"
}
