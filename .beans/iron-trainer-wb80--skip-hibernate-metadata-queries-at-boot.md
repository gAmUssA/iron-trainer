---
# iron-trainer-wb80
title: Skip Hibernate metadata queries at boot
status: completed
type: task
priority: normal
created_at: 2026-12-26T19:17:44Z
updated_at: 2026-12-26T19:24:42Z
---

Epic: iron-trainer-f36g

Hibernate makes 5 database trips at every boot to read metadata the build already fixed.

- [x] Set start-offline for the production profile
- [x] Pin it with a test that boots with the production value
- [x] Count boot trips before and after on the packaged build
- [x] Full backend suite passes

## Summary of Changes

The production profile sets `quarkus.hibernate-orm.database.start-offline=true`. On the packaged JVM build with a current schema, boot trips went from 56 to 51 in the same trace, less the five metadata queries. `ProdHibernateBootTest` boots with the production value and fails without it. Development and tests keep Hibernate's startup check of the Postgres version; production no longer has it.
