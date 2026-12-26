---
# iron-trainer-uar4
title: Send the JDBC app name at connection start
status: completed
type: task
priority: normal
created_at: 2026-12-26T19:55:59Z
updated_at: 2026-12-26T20:00:11Z
---

Epic: iron-trainer-f36g

The Postgres driver names the app with a separate SET on every new connection. It can send the name while connecting.

- [x] Set assumeMinServerVersion=9.0 on the datasource
- [x] Test that a pooled connection gets its name from the connection parameters
- [x] Count connection trips before and after on the packaged build
- [x] Confirm the deploy health check fails when the database is unreachable
- [x] Full backend suite passes

## Summary of Changes

The datasource sets `assumeMinServerVersion=9.0`, so the driver sends `application_name` with the connection. On the packaged JVM build, a boot with two connections went from 56 to 54 trips. `JdbcApplicationNameTest` checks the name and where it came from, and fails without the setting. `/q/health` answers 503 when the database is unreachable, and the app exits when its first connection is rejected. Not tested against the hosted pooler or with TLS.
