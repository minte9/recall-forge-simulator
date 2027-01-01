# RecallForge Simulator

A small Spring Boot service (Java 21, Gradle, port 9191) that drives a running
RecallForge instance over HTTP as virtual users. It has no database and no UI.
RecallForge itself lives in a separate repository.

## Guides

Read only the guide that matches the task, before starting it:

- Backend code, RecallForge client, configuration: `.agents/backend-engineer.md`
- Writing or reviewing tests: `.agents/test-engineer.md`
- Unit tests: `.claude/unit-testing.md`
- Integration tests: `.claude/integration-testing.md`
- Bugs and suspicious behavior: `.claude/debugging.md`

If no suitable guide exists, ask whether a new one should be created before
inventing new conventions.

## Commands

- Test: `./gradlew test --offline`
- Build the jar: `./gradlew bootJar`
- Run in Docker: build the jar first, then `docker compose up -d --build`
  (needs `APP_SIMULATION_SECRET` and the external `recallforge-lab` network)

## Rules

- Never commit or print `.env` or the simulation secret.
- Do not add dependencies without approval.
- After merging a task branch into `main`, delete the local branch with
  `git branch -d` (never `-D`).
