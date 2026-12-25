# 0072: Larger AI reply limit and checked sport names

- Status: Accepted
- Date: 2026-12-24
- Supersedes: the 4000-token and 60-second limits in 0028

## Context

Claude Haiku 5.5 needed 5626 to 7991 tokens for one week of workouts, over half of it
thinking. With a 4000-token limit the reply came back empty and the app used its template.
The model also wrote `run` instead of `Run`. The session caps look sports up by exact name,
so a run got the 4 hour default instead of 2.5 hours, and activity matching missed it.

## Decision

- Replies may use up to 16000 tokens. Calls may take up to 120 seconds, because a longer
  reply takes longer to write.
- The prompt lists the allowed sports: Swim, Bike, Run, Brick and Strength.
- The app ignores letter case, drops rest days, and uses the template for any other sport.

## Consequences

- The limit is a ceiling. Only tokens that are written cost money.
- When the AI host hangs, the template appears after 120 seconds instead of 60. Plan,
  check-in and nutrition requests from the web and iPhone apps run as background jobs.
