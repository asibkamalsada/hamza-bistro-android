# 0001. A native app, because a push is not an alarm

- Status: accepted
- Date: 2026-10

## Context

The installed `/orders` PWA got a Web Push per order. A push plays once, on
the ringer; whether it arrives depends on Chrome, Google's push service and
each maker's battery saver; and page sound needs a tap and stops when the
page sleeps. Orders were missed.

## Decision

An Android app whose foreground service, while a device is on shift, watches
the queue itself (Supabase Realtime plus a 25-second poll) and rings on the
alarm stream, over the lock screen, until the order is accepted or declined
anywhere. No Firebase, no Google services, no new server secrets.

## Consequences

- The app does what the website's staff pages do, plus the alarm and
  printing; features are added to both.
- The service must survive reboots, updates and battery savers; that code
  lives in `app/station/`.
