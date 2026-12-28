---
# iron-trainer-p0ox
title: Update backend dependencies to December 2026 releases
status: completed
type: task
priority: normal
created_at: 2026-12-24T05:06:51Z
updated_at: 2026-12-24T05:07:08Z
---

Quarkus 3.37.3 to 3.40.2.1 with its Mandrel digest, plus library, test and runtime image updates.

- [x] Update pom.xml, Dockerfile and the CI builder digest together
- [x] Full test suite passes
- [x] Native production image builds and starts against Postgres 17
- [x] Forged Apple token is rejected with 401 in the native image

## Summary of Changes

Moved the backend to Quarkus 3.40.2.1 and updated its libraries, test tools, Mandrel digest and runtime base image. Quarkus 4 is tracked separately in iron-trainer-013t. WireMock 4 is still in beta, and GitHub Action majors need a separate decision.
