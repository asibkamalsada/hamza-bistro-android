# 0004. The server builds the ticket and keeps the rules

- Status: accepted
- Date: 2026-10

## Context

An APK on a tablet can be weeks old. Rules and printouts built into it would
differ from the website's.

## Decision

The app calls the same Postgres functions as the website and shows their
`HB` errors; it decides nothing the database decides. Ticket bytes come from
the `print-ticket` edge function, and printing uses the shared
`claim_print` / `finish_print` protocol, so each order prints exactly once
across devices.

## Consequences

- Changing the ticket or a rule is a website deploy, not a new APK.
- A feature that needs a new function lands in the website first; the app
  pull request merges after it.
