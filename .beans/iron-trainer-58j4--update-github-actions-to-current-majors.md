---
# iron-trainer-58j4
title: Update GitHub Actions to current majors
status: completed
type: task
created_at: 2026-12-24T05:51:53Z
updated_at: 2026-12-24T05:51:53Z
---

Approved by the owner on 2026-12-24.

- [x] Read the release notes of every major that was skipped
- [x] Bump the versions

## Summary of Changes

checkout v7, setup-node v7, setup-java v6, setup-qemu v4, setup-buildx v4, login v4, metadata v6 and build-push v7. The majors move to Node 24 and need runner 2.327.1, which GitHub-hosted runners have. No removed input is used here. publish-image only runs on main, so its actions are proven by the run after the merge.
