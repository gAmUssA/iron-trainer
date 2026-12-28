---
# iron-trainer-37md
title: 'Backend v2: Quarkus + GraalVM migration (post-race, Oct–Dec 2026)'
status: completed
type: milestone
priority: normal
created_at: 2026-07-15T18:20:04Z
updated_at: 2026-12-24T05:21:38Z
---

Strangler migration of the FastAPI backend to Quarkus + GraalVM native on Railway. DO NOT START before the Sep 26 race. Plan: docs/research/quarkus-graalvm-migration.md (~21-40pd over 2-3 months). LangChain4j mandated for LLM (native json_schema PROVEN in spikes/lc4j-structured-output — capability flag mandatory). Postgres-only local dev via Dev Services; Flyway squash-baseline; both apps share one Postgres during the strangle.

**Decision (Viktor, 2026-07-15): not waiting until October — migration starts NOW, in phases.** Post-race caution note superseded; strangler discipline still applies (working product stays working).

## Summary of Changes

Validated 2026-12-24. All five phases are complete. FastAPI is decommissioned and backend-v2 serves production. Follow-ups are tracked separately in y2yz and 39ry.
