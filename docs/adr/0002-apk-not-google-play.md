# 0002. Installed from an APK, never Google Play

- Status: accepted
- Date: 2026-10

## Context

The app is for the shop's own tablet and a few staff phones. It uses
permissions Play reviews closely (full-screen alarms, call screening,
installing packages).

## Decision

CI signs the release APK on every push to `main` and publishes it as a
GitHub release. Devices install it from there, and the app offers
**Installieren** for a newer release itself.

## Consequences

- A merge to `main` is a release; there is no store review in between.
- The in-app updater installs only an APK with this app's id, signed with
  the release key. The key lives only in the repository's secrets.
