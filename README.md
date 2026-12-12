# Hamza Team (Android) – the shop's tablet, and the drivers' phones

The shop's own app for working the orders: on **the one tablet in the
shop**, where orders are accepted and from which they print, and if wanted
on the drivers' phones. No cart — everything the staff pages of
[hamza-bistro-web](https://github.com/asibkamalsada/hamza-bistro-web) had
(the queue, the history, what is sold out, the delivery hours, who hears
about orders), and the one thing a web page cannot do:

**an alarm that rings until somebody answers the order.** In a loop, on
the alarm stream, over the lock screen with the screen switched on, like an
incoming call — through "silent", and through Do Not Disturb as long as
alarms are allowed there (Android's default), with the volume turned up
while it rings if somebody turned it down. It stops on
every device the moment the order is accepted or declined anywhere: in the
app, on the website, in Telegram.

It is also the print station it grew out of: the device beside the
Bluetooth receipt printer prints every order the moment it comes in — before
it is accepted — with the screen off, and says out loud when a ticket did
not come out.

Installed from an APK, never through Google Play.

## Why an app, after the PWA

The installed `/orders` (the PWA) gets a Web Push per order and one every
30 seconds while it waits. In practice that was not enough:

- **A push is a notification, not an alarm.** It plays once, on the
  ringer, and a phone on silent or in an apron pocket over a fryer does not
  make it heard. The reminders help, but each is still one ping.
- **Whether it arrives at all depends on the phone.** Web Push travels
  through Chrome and Google's push service, and each maker's battery saver
  has its own idea about both. Some devices were reliable, some were not.
- **Sound needs a tap** ("Schicht starten") and stops when the page sleeps.

The app does not depend on a push: while a device is on shift, a
foreground service keeps the queue in view itself — Supabase Realtime,
with a 25-second poll underneath, as `/orders` does — and rings from the
device. No Firebase, no Google services, no new secrets on the server.

## Documentation

The rest lives in [`docs/`](docs/). Shared words (Storno, TSE, Druckstation, …) are in the website's [glossary](https://github.com/asibkamalsada/hamza-bistro-web/blob/main/GLOSSARY.md); why things are built the way they are is in the [decision records](docs/adr/).

| Topic | What is in it |
| --- | --- |
| [One tablet in the shop](docs/features.md) | What the app does: queue, Neue Bestellung, calls, alarm, Fahrer, … |
| [How it works, and security](docs/how-it-works.md) | Printing, the code layout, security |
| [Setting it up and building](docs/setup-and-building.md) | Server side, each device, updates, building the APK |
| [The own CI runner](docs/ci-runner.md) | Where CI runs when GitHub's minutes run low |
| [The street list](docs/street-list.md) | The streets the address field knows |
| [Agent skills](docs/agents/) | Issue tracker, labels and domain docs for the agent skills |
