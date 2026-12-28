---
# iron-trainer-ui2n
title: Production build cannot read AI replies
status: completed
type: bug
priority: high
created_at: 2026-12-25T04:12:08Z
updated_at: 2026-12-25T04:12:08Z
---

Anthropic returned a valid 26-week plan on 2026-12-25 and the app fell back to its template with OutputParsingException.

- [x] Reproduce with the production image and a fake AI
- [x] Register the reply records for the native build
- [x] Keep the reply text out of the log

## Summary of Changes

The native build dropped the reflection data for the nested reply records, so season, week and nutrition replies all failed there while passing in JVM tests. Checked by running the production image before and after the fix. Failed calls now log one short root cause instead of the whole reply.

CI still does not cover this: its image check starts the app but makes no AI call.
