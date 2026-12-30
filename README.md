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

Docker Compose reads the secret from `.env`, which must never be committed. It
sets the base URL to `http://recallforge-app:9090`.

## Run

Locally, with `APP_SIMULATION_SECRET` exported in your shell:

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
`409 Conflict`.

Check progress, then verify the saved result:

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
| GET    | `/api/simulator/population/status`           | Show whether a population is running    |

`test-review` takes the optional query parameters `category` (default `Java`)
and `strategy` (default `GOOD`).

A simulation ends with one of these statuses: `COMPLETED`, `NO_REVIEWS_DUE`,
`DAILY_LIMIT_REACHED`, `DAILY_QUESTION_LIMIT_REACHED`, `PRACTICE_REQUIRED` or
`FAILED`.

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
