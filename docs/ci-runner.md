# The own CI runner

CI ([`.github/workflows/android.yml`](../.github/workflows/android.yml)) runs
on GitHub's runners until this month's included Actions minutes are 75 %
used, then on the shop's own runner until the month ends
([ADR 0007](adr/0007-own-runner-as-overflow.md)). Which one is decided by
the repository variable **`ANDROID_RUNNER`**: unset means GitHub, `hb-android`
means the own runner.

## Where it is

A container (CT 160, `ci-runner`, Ubuntu 24.04, unprivileged) on the home
server. It hangs on a bridge of its own (`vmbr2`, NAT): it reaches the
internet, but neither the home network nor the host nor the other
containers. The release key passes through it during a release build, so it
must stay that way.

- [`scripts/ci-runner/setup-runner.sh`](../scripts/ci-runner/setup-runner.sh):
  run as root in the container; installs JDK 21, the Android SDK, `gh` and the
  Actions runner (checked against its published checksum), unregistered.
- [`scripts/ci-runner/hb-ci-switch`](../scripts/ci-runner/hb-ci-switch) with
  its `.service` and `.timer`: hourly, reads the month's minutes and sets or
  deletes `ANDROID_RUNNER`. It never switches to the own runner while the
  runner service is not running.

## Turning it on

Only once the repository is private: in a public repository a pull request
from a fork could run its own code on the runner.

1. Register the runner (repository → Settings → Actions → Runners → New
   self-hosted runner, for its one-time token), as the user `runner`:
   `./config.sh --url https://github.com/<owner>/<repo> --token <token> --labels hb-android --unattended`,
   then as root `./svc.sh install runner && ./svc.sh start`.
2. A fine-grained token for the switch: account permission **Plan** read,
   repository permission **Variables** read and write, only this repository.
   Put it in `/etc/hb-ci-switch/token` (mode 600), and in
   `/etc/hb-ci-switch/env`: `OWNER`, `REPO`, `INCLUDED_MINUTES` (2000 on
   Free, 3000 on Pro), `RUNNER_SERVICE` (the unit `svc.sh` made).
3. `hb-ci-switch --dry-run`, then `systemctl enable --now hb-ci-switch.timer`.
4. `pct set 160 --onboot 1`.

## When it is down

Builds on the own runner wait for it (up to a day, then fail). Delete the
variable `ANDROID_RUNNER` (repository → Settings → Secrets and variables →
Actions → Variables) and run the jobs again: they go to GitHub. The switch
sets it again next hour only while the runner service runs.

The own runner is much slower than GitHub's (a Celeron), so its build may
take up to 120 minutes instead of 30.
