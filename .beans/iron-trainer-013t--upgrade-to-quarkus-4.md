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
- [x] Native build in CI
- [x] Decide whether to accept the pre-release Hibernate: no, hold until it is final (owner, 2026-12-24)
- [ ] Move to a Quarkus release with final Hibernate ORM 8 and Jakarta Persistence 4
- [ ] Move to quarkus-langchain4j 2.1 or later and remove the `ObjectMapperHolder` build argument
- [ ] Rerun the tests, the native build and the old-to-new comparison, then merge and check the live site

## Findings

Quarkus 4.0.2.1 ships Hibernate ORM 8.0.0.CR2 and Jakarta Persistence 4.0.0-M8. Both are pre-release versions.

Production runs PostgreSQL 17.6, so the PostgreSQL 16 minimum is met.

The first native build failed: the Anthropic extension 2.0.0 initializes `AnthropicRestApi$ObjectMapperHolder` at build time. A build argument now moves that to run time.

## On hold

Checked on 2026-12-24:

- The newest Hibernate ORM 8 is 8.0.0.CR3 and the newest Jakarta Persistence 4 is 4.0.0-M8. Neither is final.
- The Quarkus 4.0 branch uses CR2. The main branch, which becomes 4.1, uses CR3.
- quarkus-langchain4j 2.1.0.CR1 fixes the native build failure, so the workaround can go once 2.1 is final.

Checked again on 2026-12-28: 4.0.2.1 is still the newest Quarkus platform and quarkus-langchain4j 2.1 is still a release candidate, so the hold stands. The branch was brought up to date with `main`, and its decision record became ADR 0084 because 0072 was taken.
