# 0006. Public repository; nothing rests on secrecy

- Status: accepted
- Date: 2026-10

## Context

The repository and its releases are public. The devices lie on a counter or
in pockets.

## Decision

What an account may do is decided by the database alone. The values in
`gradle.properties` are the public ones the website ships too. The device
keeps no password, only a refresh token sealed in the Android Keystore;
backups are off; lock screens never show a name, phone number or address.

## Consequences

- Never commit account addresses, names, passwords or the release key, nor
  put them in issues or releases.
- Logs never carry a token or anything about a customer.
- See [../how-it-works.md](../how-it-works.md#security).
