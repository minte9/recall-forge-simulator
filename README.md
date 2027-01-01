# RecallForge Simulator

A small Spring Boot service that drives a running RecallForge instance over HTTP
as virtual users. It creates the users, imports starter packs for them, answers
their daily reviews and reports scores, XP, session outcomes and throughput.

The simulator has no database and no UI. RecallForge lives in a separate
repository.

## How it works

1. Each virtual user (such as `virtual-user-0001`) gets its own login session.
2. Initialization creates the user and imports the requested starter packs.
3. A simulation answers due reviews until the requested count is reached, no
   reviews are due, or RecallForge reports a limit.
4. Answers are markers such as `SIMULATED_GOOD`, which RecallForge must score
   with a fixed value. Any other score marks the session as `FAILED`.

| Strategy  | Expected score                         |
|-----------|----------------------------------------|
| `PERFECT` | 1.0                                    |
| `GOOD`    | 0.8                                    |
| `POOR`    | 0.3                                    |
| `MIXED`   | 20% perfect, 50% good, 30% poor        |

A population run gives each user a learner profile:

| Profile    | Strategy  | Reviews per session | Default share |
|------------|-----------|---------------------|---------------|
| `EXPERT`   | `PERFECT` | 20                  | 10%           |
| `REGULAR`  | `GOOD`    | 10                  | 40%           |
| `BEGINNER` | `POOR`    | 5                   | 20%           |
| `TYPICAL`  | `MIXED`   | 10                  | 30%           |

## Requirements

- Java 21
- A running RecallForge instance with its simulation API enabled
- Docker with Compose, to run in a container
- `jq`, for the verification script

## Configuration

| Variable                | Default                 | Description                          |
|-------------------------|-------------------------|--------------------------------------|
| `RECALLFORGE_BASE_URL`  | `http://localhost:9090` | RecallForge address                  |
| `APP_SIMULATION_SECRET` | empty                   | Secret shared with RecallForge       |
| `RECALLFORGE_TIME_ZONE` | `UTC`                   | Timezone RecallForge runs in         |
| `SIMULATOR_SESSION_TIME` | `09:00`                | Local time of multi-day sessions     |
| `SIMULATOR_MAX_CONCURRENCY` | `100`               | Highest `concurrency` of a request   |

Docker Compose reads the secret from `.env`, which must never be committed. It
sets the base URL to `http://recallforge-app:9090`.

## Run

Locally, with `APP_SIMULATION_SECRET` exported in your shell:

```sh
read -rsp "Simulation secret: " APP_SIMULATION_SECRET
echo

export APP_SIMULATION_SECRET
echo "Secret length: ${#APP_SIMULATION_SECRET}"
```

```sh
curl -sS \
  http://localhost:9090/api/simulation/time/virtual-user-18000 \
  -H "X-Simulation-Secret: $APP_SIMULATION_SECRET"
```

```sh
./gradlew bootRun
```

In Docker, on the external `recallforge-lab` network:

```sh
docker network create recallforge-lab   # only if it does not exist
./gradlew bootJar
docker compose up -d --build
docker compose logs -f simulator
docker compose down
```

The service listens on port 9191.

## Common commands

Check the service and its connection to RecallForge:

```sh
curl http://localhost:9191/actuator/health
curl http://localhost:9191/api/simulator/connection
```

Initialize one user, then run a simulation of up to 10 reviews (maximum 100):

```sh
curl -X POST http://localhost:9191/api/simulator/initialize/virtual-user-0001 \
  -H 'Content-Type: application/json' \
  -d '{"categories": ["Java"]}'

curl -X POST http://localhost:9191/api/simulator/run/virtual-user-0001 \
  -H 'Content-Type: application/json' \
  -d '{"category": "Java", "reviewCount": 10, "answerStrategy": "GOOD"}'
```

Run a population and save the result:

```sh
curl -X POST http://localhost:9191/api/simulator/population/run \
  -H 'Content-Type: application/json' \
  -d '{
    "userCount": 10,
    "startUserId": 1,
    "categories": ["Java"],
    "categoriesPerUser": 1,
    "distribution": {"expert": 10, "regular": 40, "beginner": 20, "typical": 30}
  }' \
  -o population-result.json
```

`distribution` is optional, but its percentages must sum to 100. Each category
must be a non-empty RecallForge starter pack. The request returns when the whole
run is finished. Only one population can run at a time; a second request gets
`409 Conflict`. The optional `concurrency` and `seed` are described in
[Population execution](#population-execution).

Simulate several days, one session per user and day:

```sh
curl -X POST http://localhost:9191/api/simulator/population/run-multi-day \
  -H 'Content-Type: application/json' \
  -d '{
    "days": 10,
    "population": {
      "userCount": 2,
      "startUserId": 20000,
      "categories": ["Java"],
      "categoriesPerUser": 1,
      "distribution": {"expert": 50, "regular": 0, "beginner": 50, "typical": 0}
    }
  }' \
  -o population-multi-day.json
```

See [Multi-day simulations](#multi-day-simulations) for the rules and
[Learning statistics](#learning-statistics) for the results.

Check progress, then verify the saved single-day result:

```sh
curl http://localhost:9191/api/simulator/population/status
./scripts/verify-population.sh population-result.json
```

## API

| Method | Path                                         | Purpose                                 |
|--------|----------------------------------------------|-----------------------------------------|
| GET    | `/api/simulator/connection`                  | Check that RecallForge responds         |
| POST   | `/api/simulator/test/{virtualUserId}`        | Create a user, log in, read dashboard   |
| POST   | `/api/simulator/initialize/{virtualUserId}`  | Create a user and import starter packs  |
| POST   | `/api/simulator/test-review/{virtualUserId}` | Answer one review, with full details    |
| POST   | `/api/simulator/run/{virtualUserId}`         | Run a simulation for one user           |
| POST   | `/api/simulator/population/run`              | Initialize and simulate many users      |
| POST   | `/api/simulator/population/run-multi-day`    | Simulate many users over several days   |
| GET    | `/api/simulator/population/status`           | Show whether a population is running    |

`test-review` takes the optional query parameters `category` (default `Java`)
and `strategy` (default `GOOD`).

A simulation ends with one of these statuses: `COMPLETED`, `NO_REVIEWS_DUE`,
`DAILY_LIMIT_REACHED`, `DAILY_QUESTION_LIMIT_REACHED`, `PRACTICE_REQUIRED` or
`FAILED`.

## Population execution

Both population endpoints take two optional fields, next to `userCount`. The
`execution` section of the result shows what was used.

| Field | Default | Meaning |
|-------|---------|---------|
| `concurrency` | 1 | Users to simulate at the same time, up to `SIMULATOR_MAX_CONCURRENCY`; otherwise `400 Bad Request` |
| `seed` | none | Whole number that makes the simulator's random choices repeatable |

### Concurrency

Both endpoints first initialize all users and then run their sessions, one per
user, or one per user and day. Up to `concurrency` users are worked on at the
same time; the requests of one user always stay in sequence. Results are in the
order of the user IDs. A multi-day run only starts a day when every session of
the previous one has ended.

| `execution` field | Meaning |
|-------------------|---------|
| `requestedConcurrency` | As in the request |
| `initializationConcurrency` | Workers of the initialization: never more than there are users |
| `effectiveConcurrency` | Workers of the review sessions, on each day: never more than there are users to simulate, 0 if no session ran |

These are capacities, not measurements. They say how many users could be worked
on at once; the peak that was really reached is not measured and can be lower,
for example when sessions are very short.

A user that fails doesn't stop the others. Requests that may have been carried
out, such as an answer whose response was lost, are never sent again.

If the request's own thread is interrupted, such as when the simulator is shut
down, sessions that are running still finish, but the run may end with an error
and without a result. There is no endpoint to cancel a run.

### Seeds

With a seed, each user's learner profile and categories, the category of each
session and the `MIXED` answers are the same every time. They depend on the
user's position in the population and the simulated day, not on the user ID or
on the order users run in. To repeat an experiment, use new user IDs with the
same seed, `userCount`, `distribution`, `categoriesPerUser` and `categories`, in
the same order. Without a seed every run is different.

A seed repeats what the simulator chooses, not what RecallForge does. Results
can still differ because of:

- RecallForge's version, starter packs, limits and settings.
- Users that have a history already.
- Failed requests, timeouts and restarts.
- The calendar date: goal days are counted per month, and a single-day run can
  cross midnight.
- Topics that are equal in RecallForge's ordering, which has no fixed order for
  them.

Durations and reviews per second always differ.

### Users in use

A virtual user can only be in one operation at a time. Another one gets
`409 Conflict` before anything is sent to RecallForge. This covers `test`,
`initialize`, `test-review`, `run` and both population endpoints. A population
reserves all its users, or none if one is busy, from before the initialization
until the run ends, also between simulated days.

This only works within one simulator instance. It doesn't stop a second
instance, or requests sent directly to RecallForge, from using the same user.

## Multi-day simulations

RecallForge gives each virtual user a clock that can only move forward. The
simulator advances it before each session, so RecallForge's own scheduling,
daily limits and rewards run on simulated days.

- Users are created and import their starter packs once, at real time. Day one
  is the next calendar day; every session starts at `SIMULATOR_SESSION_TIME`.
- Days run one after the other. Within a day, up to `concurrency` users run at
  the same time, each advancing the clock, doing the session and checking the
  clock again.
- Use new user IDs for each run. Users whose clock is already ahead are listed
  in `excludedUsers`.
- Limits: 100 users, 180 days, and 1,000 users multiplied by days.
- `RECALLFORGE_TIME_ZONE` must be the timezone RecallForge runs in. A run stops
  if the UTC offsets differ, but zones that share an offset look the same.

A `FAILED` session only counts for that user and day. The whole run stops, with
`status` `ABORTED`, an `abortReason` and the results so far, when RecallForge is
unavailable or a clock can't be trusted. Both cases return HTTP 200, so check
`status`.

When a run stops, sessions that are already running finish and are included; no
other user and no later day is started. Which users the last day covers then
depends on timing. If several problems occur on the same day, `abortReason`
gives `CLOCK_INCONSISTENT` before others, and the log has all of them.

RecallForge keeps clocks in memory. If it restarts between sessions, the
simulator restores them and counts it in `clockRecoveries`. If a session may
have run on a reset clock, the run stops, because its reviews may have the wrong
date.

`clocksMissingAfterSession` counts, per day, the clocks that RecallForge
reported as missing when the simulator checked them after the session. Such a
clock is **not verified**. No review can have a wrong date, as RecallForge
refuses to work without the clock, and the next day restores it. After the last
day nothing does: the run is still `COMPLETED`, but those clocks stay missing and
the final snapshots of their users fail.

### Durations

All durations are wall-clock time. None is a sum of session durations, which
overlap when users run at the same time.

| Field | Covers |
|-------|--------|
| `days[].durationMs` | From the start of the day until all its sessions, with their clock checks, have ended. No snapshots |
| `statistics.durationMs` | From opening the clocks until the last day ended, minus the time spent reading snapshots. The clock checks after snapshots are included, so it is a bit more than the days together |
| `learning.timing.analyticsDurationMs` | Reading snapshots, one user at a time and never during sessions |
| `totalDurationMs` | The whole run, with the initialization |

## Learning statistics

The multi-day result has a `learning` section with the learning state of the
whole population and of each learner profile over time.

- Snapshots are taken before day one (day 0), every `snapshotIntervalDays` days
  (optional, next to `days`; default 7, `0` for none in between) and after the
  last day. They are read one user at a time, after all sessions of that day,
  and never move a clock.
- Each one is a login of its own with one dashboard request per category and one
  topics request.
- `comparison` goes from the initial snapshot to the latest one that reached
  every user, and covers only users that are in both (`matchedUsers`). All
  profiles use the same two dates.
- A snapshot that fails is listed in `failures` and leaves that user out of that
  day's figures. The run goes on, unless the clock check after it fails: that
  aborts the run as usual.
- Snapshot `status`: `COMPLETE`, `PARTIAL` (some users failed), `FAILED` (all
  did) or `INTERRUPTED` (the run stopped first). `latestIsFinal` is `false`
  when the comparison doesn't reach the last day.
- If a run stops during the sessions of a scheduled day, that day has no
  snapshots: it is `INTERRUPTED` with 0 `users` and `null` figures. That means
  unknown, not zero progress, and `comparison` uses an earlier day, or is `null`
  without one.

A value that can't be calculated is `null`, not 0. `users`, `totalTopics`,
`observedReviewedTopics`, `topicsWithObservedInterval` and `completedReviews`
are the numbers behind the averages.

From RecallForge:

| Field | Meaning |
|-------|---------|
| `masteredTopics`, `masteryPercentage` | RecallForge's mastery rule; percentage of total topics |
| `almostMasteredTopics` | One good review short of mastery; leaves out the mastered ones |
| `retainedTopics` | RecallForge's `reviewedTopics`: good memory score and not due now. Not the number of topics ever reviewed |
| `overallTopicRetentionRate` | Retained / total topics |
| `dueTopics` | Due now, new topics included |
| `averageMemoryScore` | Per topic. Topics without answers keep the default score of 0.6 |
| `averageStreakDays` | Per user, using the longest category streak |
| `totalXp` | Sum of the user's categories, with any XP from before the run |

Observed by the simulator, from the answers it got back:

| Field | Meaning |
|-------|---------|
| `observedReviewedTopics` | Different topics answered |
| `topicCoverage` | Observed reviewed / total topics |
| `reviewedTopicRetentionRate` | Retained / observed reviewed topics; `null` if the review history is incomplete |
| `reviewRepetitionRatio` | Completed reviews / observed reviewed topics |
| `averageObservedTopicMemoryScore` | Memory score of the observed topics only |
| `averageAnswerScore` | Per completed review |
| `latestObservedIntervalDays` | Days -> topics, see below |

If RecallForge saves an answer but the response is lost, the simulator doesn't
see that review. Observed counts are therefore lower bounds, a topic without an
observed review may still have been reviewed, and `reviewRepetitionRatio` can be
off. Reviews from before the run aren't observed either, so use new user IDs.

`usersWithIncompleteHistory` counts the users this concerns: those with a failed
session (`usersWithFailedSessions`), or with an unobserved topic that is not due
or has another memory score than the other unobserved ones, which only a review
changes. With even one such user, `reviewedTopicRetentionRate` of the population
and of that user's profile is `null`, as it could be too high.
`overallTopicRetentionRate` doesn't depend on observed reviews and stays
available. Both rates go from 0 to 1.

Undetected: reviews from before the run that left every unobserved topic due
with the same score.

`latestObservedIntervalDays` is the interval RecallForge chose at each topic's
latest observed review: from that review's date to the next one's. It is not
the time left until the next review, which gets shorter every day.

`timing` separates the learning time from the time spent on snapshots, and
gives the second as a percentage of the first. The execution statistics leave
snapshot time out.

### Reading a 30-day run

These follow from RecallForge's rules and are not simulator errors:

- `EXPERT` users reach no mastery. It takes three good reviews, and after
  perfect answers those are 14 and then 25 days apart: day 40 at the earliest.
  They show up as almost mastered instead.
- `EXPERT` streaks can be 0 at the end. With 129 topics everything is reviewed
  twice by day 21, nothing is due afterwards, and a streak needs a review
  today or yesterday.
- `BEGINNER` users keep answering the same 5 topics. Weak answers are due again
  the next day, and RecallForge puts reviewed topics before new ones. Their
  `averageMemoryScore` mostly shows the default score of the other topics; use
  `averageObservedTopicMemoryScore`.

See [Business logic concerns](docs/business-logic-concerns.md) for the rules
behind this, and
[the reference run](reports/phase-06/20-users-30-days.md) for the figures.

Compare profiles on several figures, or run for more days, before calling one
better than another.

## Tests

```sh
./gradlew test --offline
```

`--offline` needs the dependencies to be in the Gradle cache already; leave it
out on the first run.

These tests stub RecallForge. The user isolation test needs a running instance
and is skipped by default. To include it, with `APP_SIMULATION_SECRET` exported:

```sh
RUN_INTEGRATION_TESTS=true ./gradlew test --offline
```

It creates `virtual-user-5100` and `virtual-user-5101` in that instance.

## Clock recovery tests

These restart a real RecallForge container and check what happens to the
virtual users' clocks. They need `docker`, `curl`, `jq`, and the RecallForge,
PostgreSQL and simulator containers running on the same machine, with mock AI
enabled.

> **Warning:** restarting RecallForge clears the in-memory clocks of **all**
> virtual users. The scripts ask you to type the container name first;
> `--confirm-restart` skips the question. PostgreSQL is never restarted.

```sh
# 07A: lose a clock in a restart and restore it
./scripts/test-clock-recovery.sh --user-id 46000

# 07B: restart during a multi-day simulation (4 users, 20 days)
./scripts/test-restart-during-simulation.sh --mode live --start-user-id 47000
./scripts/test-restart-during-simulation.sh --mode paused --start-user-id 47100
```

Each takes about a minute. Every run needs unused user IDs, and creates those
users. `--users`, `--days`, `--trigger-day` (restart once this day has reviews),
`--category` and `--timeout` change the 07B run.

The scripts don't read `.env`: requests that need the simulation secret run
inside the RecallForge container. The database is only read.

### Reading the result

Whether the test passed and whether the simulation completed are two things:

| `validation` | Exit code | Meaning |
|--------------|-----------|---------|
| `PASSED` | 0 | All checks passed; for 07B, see `simulation.outcome` |
| `FAILED` | 1 | A check failed, or the test couldn't go on |
| `INCONCLUSIVE` | 2 | A precondition failed, or the simulation never met the restart |
| `ERROR` | other | The script stopped unexpectedly |

| `simulation.outcome` (07B) | Meaning |
|----------------------------|---------|
| `RECOVERED` | Clocks were restored and all days completed. Sessions may have failed, see `failedSessions` |
| `SAFE_ABORT` | The simulation stopped without completing. Valid under the current policy, but **not** a recovery |

In `live` mode expect `SAFE_ABORT`: the simulator doesn't wait for RecallForge
to come back. `paused` mode pauses the simulator during the restart, so that it
only meets the lost clocks and not the downtime. Its `RECOVERED` does not show
that a live outage is survived.

The simulator is unpaused however the script ends. If the whole machine went
down, run `docker unpause recallforge-simulator`.

Reports are saved as JSON in `reports/recovery/`, which Git ignores. See
[the findings](docs/recovery-findings.md) for results and limitations.


## Tunel

Run this command on your laptop, not on the OptiPlex:

```sh
ssh -N -L 19090:127.0.0.1:9090 -L 19191:127.0.0.1:9191 optiplex
```

This opens both SSH tunnels:

Application	Laptop URL 

RecallForge	http://localhost:19090  

Simulator	http://localhost:19191
 
Keep the terminal open while using the applications.

- -N — establishes the tunnel without opening a remote shell.
- -L — forwards a local port to the corresponding OptiPlex port.

To verify connectivity from another laptop terminal:

curl -I http://localhost:19090/login

curl -sS http://localhost:19191/api/simulator/connection


To close both tunnels, press Ctrl+C. 
No firewall changes are required. This assumes your existing optiplex SSH alias is still configured.