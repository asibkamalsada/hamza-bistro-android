# Hamza Team (Android)

The shop's staff app: the order queue, the alarm that rings until an order is
answered, printing to the Bluetooth receipt printer, phone orders and the
till screens. Kotlin, two modules: `core` (plain Kotlin) and `app` (Android).
It is a client of the website's Supabase project; the database and its
functions live in [hamza-bistro-web](https://github.com/asibkamalsada/hamza-bistro-web).

## Read first

- The website's [glossary](../hamza-bistro-web/GLOSSARY.md)
  ([on GitHub](https://github.com/asibkamalsada/hamza-bistro-web/blob/main/GLOSSARY.md)):
  the shared words (Storno, Kassenbuch, Druckstation, …). Use these names.
- [docs/adr/](docs/adr/) here, and the website's
  [docs/adr/](https://github.com/asibkamalsada/hamza-bistro-web/tree/main/docs/adr),
  which apply here too.
- [README.md](README.md) and the `docs/` file for the area you touch.
  [docs/how-it-works.md](docs/how-it-works.md) maps the code.

## Hard rules

- **A merge to `main` is a release**: CI signs the APK and publishes it, and
  devices offer to install it ([ADR 0002](docs/adr/0002-apk-not-google-play.md)).
  Work on a branch. When it is done and green, push it and open a pull
  request. Merge only when the owner says so.
- **The database decides** ([ADR 0004](docs/adr/0004-server-builds-the-ticket.md)).
  The app calls the website's functions and shows their `HB` errors. A
  feature that needs a new or changed function is a web pull request first;
  this one merges after it.
- **Logic goes into `core`** with JVM tests; `app` holds only what needs
  Android ([ADR 0003](docs/adr/0003-core-is-plain-kotlin.md)).
- **Never rename the package** `de.hamzabistro.printstation`
  ([ADR 0005](docs/adr/0005-keep-the-package-name.md)).
- **The repository is public** ([ADR 0006](docs/adr/0006-public-repo-nothing-secret.md)):
  no account addresses, names, passwords or keys in code, issues or
  releases; no token or customer data in logs; no name, phone number or
  address on a lock screen or notification.

## Checks

```bash
./gradlew :core:check        # core tests + :core:shrunkTest; needs no Android SDK
./gradlew :core:check :app:lintDebug :app:assembleDebug   # with an Android SDK
```

- If there is no Android SDK (no `ANDROID_HOME`, no `local.properties`),
  only `:core:check` runs. App-module code is then uncompiled until CI builds
  the branch, which it does only once its pull request is open. Say so plainly, and write app code conservatively.
- Never run two Gradle builds in one checkout at once: it can poison the
  build cache ("Unresolved reference" everywhere); `--rerun-tasks` repairs it.
- `FilePrintLogTest > remembers across restarts` fails on Windows (file
  rename). It passes on CI.
- Something found by name or resource path can break only in the shrunk
  release: add a case to `core/src/shrunk`.

## Keeping the docs true

In the same pull request as the code: update the `docs/` file for the area
(the README is an index), add an ADR for a hard-to-reverse decision, and
change the website's glossary (a web pull request) when a shared term
appears or changes meaning.

Before building something non-trivial, run `/grill-with-docs` (from the
`mattpocock-skills` plugin). It questions the plan one decision at a time and
updates the glossary and ADRs as you go.

## Agent skills

### Issue tracker

GitHub Issues of this repository, through the `gh` CLI. See
`docs/agents/issue-tracker.md`.

### Triage labels

The five default labels: `needs-triage`, `needs-info`, `ready-for-agent`,
`ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Shared with the website: its `GLOSSARY.md` is the only glossary; ADRs are
here (app-only) and in its `docs/adr/` (shared). See `docs/agents/domain.md`.
