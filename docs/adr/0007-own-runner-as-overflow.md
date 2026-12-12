# 0007. The own runner takes over when GitHub's minutes run low

- Status: accepted
- Date: 2026-12-12

## Context

The repository is to become private, so that nothing in it can leak. Then
GitHub's runners are paid by the minute beyond the minutes the plan
includes, and the account's two repositories used more than twice the
free 2000 minutes in a month. The shop has a home server, too slow to build
everything but free to use.

## Decision

GitHub's runners build as long as less than 75 % of the month's included
minutes are used; after that a timer on the home server sets the
repository variable `ANDROID_RUNNER`, and the workflow runs on the shop's
own runner until the month ends. The runner sits in an isolated container
that reaches only the internet. See [../ci-runner.md](../ci-runner.md).

## Consequences

- Android builds stop using GitHub's minutes once the threshold is
  reached; at the end of a busy month a build takes much longer. The
  website's CI shares the minutes and is not switched, so a spending limit
  of 0 $ on the account stays the last safeguard.
- The own runner may only be registered while the repository is private.
- The release key reaches the own runner during a release build: the
  container stays isolated from the home network and is kept updated.
- If the home server is down while the variable is set, builds wait: delete
  the variable.
