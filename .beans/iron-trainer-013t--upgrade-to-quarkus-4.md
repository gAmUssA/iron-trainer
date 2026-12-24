---
# iron-trainer-013t
title: Upgrade to Quarkus 4
status: in-progress
type: task
priority: normal
created_at: 2026-12-24T05:06:51Z
updated_at: 2026-12-24T05:06:51Z
---

Quarkus 4.0.2 is out. It is a major upgrade, so it was left out of the December 2026 dependency update. Read the migration guide, check quarkus-langchain4j and BootUI support, then verify the native build.

- [x] Read the migration guide
- [x] Move to Quarkus 4.0.2.1, Jackson 3 and the Quarkus 4 build of BootUI
- [x] Full test suite
- [x] Compare API answers between the old and new versions
- [ ] Native build in CI
- [ ] Decide whether to accept the pre-release Hibernate, then merge and check the live site

## Findings

Quarkus 4.0.2.1 ships Hibernate ORM 8.0.0.CR2 and Jakarta Persistence 4.0.0-M8. Both are pre-release versions.

Production runs PostgreSQL 17.6, so the PostgreSQL 16 minimum is met.

The first native build failed: the Anthropic extension 2.0.0 initializes `AnthropicRestApi$ObjectMapperHolder` at build time. A build argument now moves that to run time.
