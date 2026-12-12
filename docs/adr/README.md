# Architecture decision records

Decisions that concern only the Android app. Decisions shared with the
website (the database keeps the rules, the till, signed data, online
payment, …) are in
[hamza-bistro-web/docs/adr](https://github.com/asibkamalsada/hamza-bistro-web/tree/main/docs/adr)
and apply here too. The shared vocabulary is the website's
[glossary](https://github.com/asibkamalsada/hamza-bistro-web/blob/main/GLOSSARY.md).

Write a record when a choice is hard to reverse or surprising. Never rewrite
an accepted one: supersede it with a new number. Copy
[0000-template.md](0000-template.md).

Records 0001–0006 were backfilled on 2026-12-07 from the docs and the
pull requests.

| # | Decision | Status |
| --- | --- | --- |
| [0001](0001-native-app-for-the-alarm.md) | A native app, because a push is not an alarm | accepted |
| [0002](0002-apk-not-google-play.md) | Installed from an APK, never Google Play | accepted |
| [0003](0003-core-is-plain-kotlin.md) | `core` is plain Kotlin; Android stays in `app` | accepted |
| [0004](0004-server-builds-the-ticket.md) | The server builds the ticket and keeps the rules | accepted |
| [0005](0005-keep-the-package-name.md) | Keep the package `de.hamzabistro.printstation` | accepted |
| [0006](0006-public-repo-nothing-secret.md) | Public repository; nothing rests on secrecy | accepted |
| [0007](0007-own-runner-as-overflow.md) | The own runner takes over when GitHub's minutes run low | accepted |
