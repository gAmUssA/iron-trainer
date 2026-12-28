# 0085: Keep ten database connections open

- Status: Proposed
- Date: 2026-12-28

## Context

The connection pool emptied after five idle minutes, so the first visit after a quiet spell
opened new TLS connections. The web app's first load sends ten requests at once.

Measured with a local PostgreSQL behind a relay that adds 24 ms per round trip, on an empty
database, with ten requests at once after an idle spell (two runs each):

| Connections kept | All ten done | Median request |
|---|---|---|
| 0 | 226 and 242 ms | 172 and 187 ms |
| 5 | 227 and 229 ms | 117 and 129 ms |
| 10 | 113 and 119 ms | 61 and 66 ms |

## Decision

- Keep ten connections open, check idle ones every 30 seconds, and replace each after an hour.
- Open them on demand, not at startup, because two versions share the limit during a deploy.

## Consequences

- The checks are network traffic, so Railway's sleep setting never pauses the app. Turning it
  back on saves nothing unless `QUARKUS_DATASOURCE_JDBC_MIN_SIZE=0` is set and the background
  check is switched off.
- The Supabase session pooler must allow at least 15 connections. During a deploy, a new
  version that needs more than the remaining ones before the old version stops can fail requests.
