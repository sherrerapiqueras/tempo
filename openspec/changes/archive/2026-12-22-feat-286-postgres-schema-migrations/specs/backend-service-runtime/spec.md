# backend-service-runtime Delta Specification

## MODIFIED Requirements

### Requirement: Backend conventions documentation
The repository SHALL document the `:backend` modular-monolith package layout, cross-feature boundary rule, dependency wiring convention, testing stack, build/verification commands, PostgreSQL persistence layer (Exposed + HikariCP + RLS multi-tenancy rules), Flyway migration and local-seeding workflow, and `docker compose` local PostgreSQL database instructions in `docs/agents/BACKEND.md`.

#### Scenario: Maintainer looks up backend architecture and commands
- **WHEN** a contributor or agent reads `docs/agents/BACKEND.md`
- **THEN** it specifies the exact package tree under `backend/src/main/kotlin/com/mandrecode/tempo/backend/`, the cross-feature service-interface boundary rule, manual constructor wiring, JUnit Jupiter test conventions, the exact `:backend` Gradle verification commands, the `#286` PostgreSQL/RLS/Flyway rules, and how to boot the local PostgreSQL stack via `docker compose up`
