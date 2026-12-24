# 0072: Quarkus 4 and Jackson 3

- Status: Proposed
- Date: 2026-12-24

## Context

Quarkus 4.0.2 is a general release. It moves to Jackson 3 and Hibernate ORM 8, and it needs
Java 21 and PostgreSQL 16 or later.

## Decision

- Use Quarkus platform 4.0.2.1 and import JSON classes from `tools.jackson`. Annotations stay
  in `com.fasterxml.jackson.annotation`.
- Keep the pinned UBI 9 Mandrel image. The Quarkus 4 default is UBI 10, and a program built
  there may not start on the UBI 9 runtime image.
- Accept the stricter request parsing: extra text after a JSON body is now a 422, and `;` no
  longer separates query parameters. No client of this app relies on either.

## Consequences

- The platform includes Hibernate ORM 8.0.0.CR2 and Jakarta Persistence 4.0.0-M8, which are
  pre-release versions. The upgrade is on hold until a platform release has the final ones.
- The app does not start on a PostgreSQL server older than 16.
- JSON responses no longer name a charset. JSON is always UTF-8, so clients are not affected.
