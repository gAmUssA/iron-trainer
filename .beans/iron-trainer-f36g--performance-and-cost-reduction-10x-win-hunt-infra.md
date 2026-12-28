---
# iron-trainer-f36g
title: 'Performance and cost reduction: 10x win hunt + infra cost/latency audit'
status: completed
type: epic
priority: normal
created_at: 2026-12-26T03:57:56Z
updated_at: 2026-12-27T04:57:15Z
---

Two tracks, 2026-12-25 to 2026-12-27: a hunt for a 10x runtime win (PRs labeled "10WH"), and an audit of infrastructure cost and latency. Every idea was measured first, and Track B ideas had to survive an adversarial review.

- [x] Track A (10x win hunt) run and checked regularly; stopped by the owner on 2026-12-26
- [x] Provider metrics reviewed (Railway and Supabase; Anthropic usage was not reachable)
- [x] Track B findings recorded, surviving ideas shipped as one PR each
- [x] Two empty "how else can we trim database trips?" rounds in a row

## Summary of Changes

Measured in production:

- First request after an idle spell: 2.6-3.0 s before, 0.16 s with Railway sleep off (trial, review the bill around 2027-01-27)
- iPhone health sync on a warm server: 628 ms (7-day median) to 83-105 ms (#162, #167)
- Main web script: 252 kB to 118 kB compressed (#169, #179)
- Startup: 1.45 s to about 1.3 s (#168, #174)
- Incremental Strava sync: 10.5 s to 4.7 s on similar runs, before #190

Measured locally, where added database latency may overstate the time saved: plan generation 5.1 s to 0.35 s (#171), full Strava sync (#165), duplicate scan (#176), long-range charts (#185), WHOOP full sync (#184), saved nutrition plan (#183), web first load (#158), and narrower reads (#157, #159 to #161, #163, #164, #181, #182, #190 to #192).

Fixes found on the way: chart range (#173), complete nights in the iPhone sync (#177), AI requests without chat history (#180), activity scope and key (#187, #189), attempt limiter (#188), self-hosted fonts (#170), iPhone readiness at launch (#172).

Closed unmerged once sleep was off: #166 (faster boot) and #175 (saved web page). Their branches are kept.

## Left open

- `perf/keep-db-connections`: keep database connections open between visits. Unfinished, not reviewed.
- Java 25 (Temurin 25.0.5.1) can compile `util/Iso` date parsing wrongly after warm-up. Java 21 and the native image were not affected in tests. Local workaround: `-XX:+UnlockDiagnosticVMOptions -XX:-ReduceAllocationMerges`. Keep the JVM image on Java 21 until this is fixed.
- `JobRunnerTest.virtualThreadJobReachesSucceeded` can fail on a busy machine: its wait gives up early.
- Two reconciles at the same moment may store a week's sessions twice (reported, not verified).
- `HealthIngest.java` contains two literal NUL characters; use the `\0` escape.
- Older builds refuse to start on the V15 schema. Going back needs the SQL in ADR 0082.
- Ideas that need a product decision: show the rule-based plan before the AI plan; a compact AI output format.
