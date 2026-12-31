---
# iron-trainer-96tx
title: ReconcileMatchTest fails on Java 25.0.5.1 with the C2 compiler
status: todo
type: bug
created_at: 2026-12-31T07:16:26Z
updated_at: 2026-12-31T07:16:26Z
---

On Temurin 25.0.5.1 (macOS arm64), ReconcileMatchTest usually fails: the test's own ReconcileReference starts to return no matches partway through the generated cases, at a different case each run.

- Clean main at c4e4675 failed 4 of 4 runs of the class alone.
- With JAVA_TOOL_OPTIONS=-XX:TieredStopAtLevel=1 (C1 only) it passes, alone and in the full suite.
- That points to a wrong optimisation by C2, not to the matching rules. CI uses Java 21.

- [ ] Find the smallest method that C2 gets wrong and check whether production code (Reconcile) can hit it
- [ ] Report it upstream or pin a working JDK for local runs
