---
# iron-trainer-t6d0
title: TestFlight build with the week strip
status: in-progress
type: task
priority: normal
created_at: 2026-12-24T18:15:54Z
updated_at: 2026-12-29T05:31:56Z
---

Ship the week strip (qa38) to internal testers.

- [x] Tester notes
- [x] Build uploaded and ready for internal testing
- [ ] Checked on a real phone, including VoiceOver

Build 0.1.0 (202612241316) went to internal testers on 2026-12-24. It was not submitted for external testing.

fastlane exited with an error again although the upload succeeded, so the notes were set separately. The error is a missing `CDUploaderStateInfoResumeFilePath`, which altool prints before "UPLOAD SUCCEEDED".

On 2026-12-29 the WeekStripTests suite passed on an iPhone 17 simulator. Use the current internal build 202612261953 for the remaining iPhone and VoiceOver check.
