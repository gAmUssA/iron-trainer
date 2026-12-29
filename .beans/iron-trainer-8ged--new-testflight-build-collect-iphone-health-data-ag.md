---
# iron-trainer-8ged
title: 'New TestFlight build: collect iPhone health data again after a long gap'
status: in-progress
type: task
priority: high
created_at: 2026-12-24T05:22:29Z
updated_at: 2026-12-29T05:49:49Z
---

The iPhone app is how sleep, HRV, resting heart rate, respiratory rate, wrist temperature, weight and VO2max reach Iron Trainer. It has not been used for a while. The last iOS commits are from 2026-08-16, and TestFlight builds stop opening 90 days after upload, so any build from then expired in November at the latest.

## Validated 2026-12-24 (Xcode 27.3, iPhone 17 simulator, iOS 27.0)

- The app, widgets and test target build. 31 of 31 unit tests pass with ad-hoc signing.
- With `CODE_SIGNING_ALLOWED=NO` one test fails (`testForgetPlanAlsoClearsTheAppGroupWidgetSnapshot`): an unsigned build has no App Group. Test runs must be signed.
- `fastlane tests` was pinned to an iPhone 16 / iOS 18.0 simulator that current Xcode does not install.
- **Data loss after a gap:** each sync re-read only the last 7 days, so everything older than a week was silently skipped when the app came back.
- `.github/workflows/ios.yml` builds the app but never runs the unit tests.

## Todo

- [x] Backfill the gap: read back to the last fully stored sync, at most 180 days
- [x] Point `fastlane tests` at a simulator current Xcode ships
- [x] Write the "What to Test" note for this build
- [x] Upload the build to TestFlight
- [x] Add signed simulator unit tests to the iOS workflow and reject empty runs
- [x] Verify the hosted iOS test run (PR #196, 605b4e8, 85 tests with zero failures)

## Test on the iPhone

- [ ] Install from TestFlight, open the app, pair again if it asks
- [ ] Settings, Apple Health: access is granted for all types
- [ ] Tap "Sync now": no error, and "last sync" updates
- [ ] In the web app the recovery charts are filled for the missing months (up to 180 days back), and earlier days are unchanged
- [ ] The admin Ingests view shows a `native` ingest with a large day count, then small ones
- [ ] Next morning, without opening the app, last night's sleep has arrived (background delivery cannot be tested in the simulator)
- [ ] Today loads the current plan, also in airplane mode

## TestFlight build

Build 0.1.0 (202612240103) was uploaded on 2026-12-24 and is ready for internal testing. It does not include the week strip. The device checks above are still open.

## Build with the sleep fix (2026-12-26)

The owner asked for a new TestFlight build with #157, #172 and #177. The "What to Test" note is rewritten for it. First open should happen in the home time zone (iron-trainer-g0tz).

On 2026-12-29 App Store Connect verified build 202612261953 as VALID and IN_BETA_TESTING internally. The en-US notes match beta_changelog.txt. No physical iPhone was available for the checks above.

Local verification on 2026-12-29 passed 85 tests on iOS 27.0 and 85 on iOS 27.1 using the workflow step.

The first hosted test build on dc72322 stopped during Swift type checking in SportStyleTests. Split the color calculations into typed steps, kept the contrast thresholds and verified all 85 tests again on the iOS 27.1 simulator.
