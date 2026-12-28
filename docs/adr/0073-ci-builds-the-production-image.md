# 0073: CI builds and starts the production image

- Status: Accepted
- Date: 2026-12-24
- Extends: 0066

## Context

Railway builds `backend-v2/Dockerfile`, but CI only compiled a native binary on the runner.
The web app stage, the build on JDK 25 and the runtime stage were first exercised by the
deployment itself, so a change could pass CI and fail to deploy.

## Decision

- The `image` job runs `docker build -f backend-v2/Dockerfile .`, starts the image against
  Postgres, waits for the health check and loads the web app and its script.
- It replaces the `native` job, because it covers everything that job did.
- It also runs for changes to `frontend/` and `.dockerignore`, which are part of the image.

## Consequences

- A passing `image` job means Railway can build and start the commit. Production settings,
  secrets and data are still only exercised by the deployment.
- Frontend changes now wait for the backend tests and the native build.
- The builder image is pinned in one place, the Dockerfile, instead of two.
