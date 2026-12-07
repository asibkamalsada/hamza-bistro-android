# 0003. `core` is plain Kotlin; Android stays in `app`

- Status: accepted
- Date: 2026-09-30

## Context

Most of the app is logic: the queue, the till, the history, phone orders.
Android tests are slow and need the SDK, which not every machine has.

## Decision

Everything that is not Android goes into the `core` module, plain Kotlin,
tested on the JVM (`./gradlew :core:check`). `app` holds only what needs
Android: the service, the alarm, BLE printing, call screening, the Keystore
and the screens. `:core:shrunkTest` runs the core again after R8, as the
release build shrinks it.

## Consequences

- New logic goes into `core` with tests; `app` code calls it.
- `:core:check` runs without an Android SDK, so it is the check every
  machine can do. `:app:*` needs the SDK or CI.
- Anything found by name or by resource path can break once shrunk: add a
  case to `core/src/shrunk` (0.2.159 closed on opening this way).
