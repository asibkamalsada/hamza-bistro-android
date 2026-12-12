# Domain Docs

How the engineering skills should consume the domain documentation when
exploring this repo. The app shares its domain with the website
([hamza-bistro-web](https://github.com/asibkamalsada/hamza-bistro-web)), so
the glossary lives there and the decisions are split between both repos.

## Before exploring, read these

- **The glossary: the website's `GLOSSARY.md`**, at
  `../hamza-bistro-web/GLOSSARY.md` when the web repo is checked out beside
  this one, else
  [on GitHub](https://github.com/asibkamalsada/hamza-bistro-web/blob/main/GLOSSARY.md).
  This repo has no glossary of its own.
- **[`docs/adr/`](../adr/) here**: decisions that concern only the app
  (alarm, APK releases, `core` vs `app`, package name, public repo).
- **The website's `docs/adr/`**, at `../hamza-bistro-web/docs/adr/` or
  [on GitHub](https://github.com/asibkamalsada/hamza-bistro-web/tree/main/docs/adr):
  decisions about the database, the till, signed data and payment. They
  apply here too.

## Where new entries go

- **Never create a `GLOSSARY.md` or `GLOSSARY-MAP.md` in this repo.** A new
  or changed term goes into the website's `GLOSSARY.md`, in a web pull
  request. When `/domain-modeling` or `/grill-with-docs` would write a
  glossary entry, write it there (in the sibling checkout, on a branch) or,
  if that isn't possible, list the entry in this pull request's description
  as a follow-up for the web repo.
- **A decision that only the app makes** goes into this repo's `docs/adr/`,
  as the next number, from `0000-template.md`.
- **A decision that changes the database, its functions or anything the
  website also follows** goes into the website's `docs/adr/`, in the web pull
  request that changes the function.

## File structure

```
hamza-bistro-web/                  ← sibling checkout
├── GLOSSARY.md                    ← the one glossary, for both repos
└── docs/adr/                      ← shared decisions (database, till, …)

hamza-bistro-android/              ← this repo
├── docs/adr/                      ← app-only decisions
├── core/
└── app/
```

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor
proposal, a hypothesis, a test name), use the term as defined in the
glossary. German terms (Storno, Kassenbuch, Druckstation, …) stay German.
Don't drift to synonyms the glossary avoids.

If the concept you need isn't in the glossary yet, that's a signal: either
you're inventing language the project doesn't use (reconsider) or there's a
real gap (note it for `/domain-modeling`, which adds it on the web side).

## Flag ADR conflicts

If your output contradicts an ADR in either repo, surface it explicitly
rather than silently overriding:

> _Contradicts ADR 0004 (the server builds the ticket), but worth reopening
> because…_

ADR numbers overlap between the two repos: name the repo when it isn't this
one ("web ADR 0008").
