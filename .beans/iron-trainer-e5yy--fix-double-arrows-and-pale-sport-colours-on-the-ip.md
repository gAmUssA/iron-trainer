---
# iron-trainer-e5yy
title: Fix double arrows and pale sport colours on the iPhone plan
status: completed
type: bug
created_at: 2026-12-24T06:33:03Z
updated_at: 2026-12-24T06:33:03Z
---

Seen in the simulator on 2026-12-24, both older than the week strip:

- [x] Each plan row shows two arrows
- [x] Sport colours (icons and dots) are under 3:1 on white in light mode. They come from SportStyle, which the widget also uses

## Summary of Changes

Removed the arrow the row drew itself, since the list already adds one. Sport colours now have a darker version for light mode, matching the web app. A test checks 3:1 on every plan background in both modes.
