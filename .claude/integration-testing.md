# Integration Testing Guide

Goal:
Verify the interaction between Spring components, and between the simulator and
the RecallForge HTTP API.

Use integration tests when:
- Testing simulator REST endpoints
- Testing `RecallForgeClient` requests, headers and response handling
- Testing virtual user sessions (login, cookie isolation, logout)
- Testing configuration binding

Rules

- Prefer existing Spring Boot test annotations.
- Load only the required Spring context.
- Do not require a running RecallForge instance; stub its HTTP responses.
- Avoid mocking Spring-managed beans unless required.
- Test real component interactions.
- Verify both success and failure scenarios (rejected login, error status, timeout).
- Use a dummy simulation secret, never a real one.
- Keep tests independent.

Before writing tests:
- Explain what integration is being verified.
- List the components involved.

After writing:
- Run only the affected integration tests.
- Report execution result.
