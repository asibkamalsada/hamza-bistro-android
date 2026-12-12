# How it works, and security

Moved here from the README unchanged.

## How it works

```
                 Supabase (the site's project)
   ┌──────────────────────────────────────────────────────────┐
   │ orders ── Realtime ──┐        staff_app_seen  (1/min)  ◄─┼── on shift
   │   ▲                  │        print_station_seen (1/min)◄─┼── printing
   │   │ PATCH status     │        claim_print / finish_print◄─┼──┐
   │   │ (from status)    ▼        print-ticket function ─────┼──┤ ESC/POS
   └───┼──────────────────┼───────────────────────────────────┘  │
       │                  │                                       │
   ┌───┴──────────────────┴────── ShiftService (foreground) ─────┴──┐
   │ OrderQueue ── QueueState ──► AlarmController ──► AlarmPlayer     │
   │   (Realtime + 25 s poll)       (AlarmPolicy)     (alarm stream,  │
   │                                     │             loop/chime)    │
   │                                     └─► full-screen notification │
   │ PrintStation ─────────────────────────────► BlePrinter ──► CY-BX58D
   └──────────────────────────────────────────────────────────────────┘
        ▲                        ▲
   QueueScreen / AlarmActivity: the same queue, the same steps (PendingSteps)
```

One foreground service, one permanent notification ("Schicht läuft · 2 neu
· 3 in der Küche"), with either or both parts:

- **the shift** — type `specialUse` — while a staff account is on shift;
- **printing** — type `connectedDevice`, which Android 14 requires of a
  service holding a Bluetooth link — while printing is switched on and a
  printer chosen.

It starts again by itself after a reboot and after an update, and holds
the CPU awake while it runs, so an order arriving with the screen off rings
in seconds.

### Printing

Every order prints **as it comes in**, status "new", while it is still
ringing and before anybody has accepted it — so the paper is in hand while
the minutes are chosen. Accepting it prints nothing more; one that is
declined leaves a ticket for the bin. Nothing has been promised yet, so the
ticket has no "fällig um" line: the card has it. An order that did not
print while it was new (the printer off, the app not running) prints once it
is accepted
([`20261013150000_print_on_arrival.sql`](https://github.com/asibkamalsada/hamza-bistro-web/blob/main/supabase/migrations/20261013150000_print_on_arrival.sql)).
Against a database from before that, a new order is refused ("moved") and
asked for again at every look, so it prints on acceptance as it used to.

The same protocol as every printing
device (`supabase/migrations/20260930150000_order_printing.sql` in the
site): the station registers with `print_station_seen` (label
`Android-App`), takes each order with `claim_print` before printing it and
reports with `finish_print`, so with the site printing somewhere too each
order still prints exactly once. The bytes come from the `print-ticket`
edge function, built with the site's own `receipt.ts`, so changing the
ticket is a deploy of the function, not a new APK. Printer off: the ticket
is given back and tried again at the next look; printed but not recorded:
kept in a small file and reported later, never printed twice.

**Tütenzettel nach jedem Bon** (Einstellungen → Bondrucker, per device,
off by default) asks `print-ticket` with `"bagSlip": true`: the answer is
the ticket and then the bag slip, one job for the printer, so it is still
one claim and one finish per order — for automatic and by-hand prints. A
`print-ticket` from before the slip ignores the flag and prints the ticket
alone; one that refuses it (a 400) is asked again for the plain ticket, and
the app logs it.

### The code

- [`core/`](../core) — plain Kotlin, tested on the JVM: Supabase Auth
  (`SupabaseAuth`, `SessionManager`), the queue (`StaffOrder`,
  `StaffQueue`, `Eta`, `SupabaseStaffBackend`, `OrderQueue`), the history
  and takings (`History`), the Kassensturz (`CashUp`), the Auswertung (`Report`, `Growth`), the Kassen-Nachschau (`Nachschau`), the Kassenbuch (`Kassenbuch`) and its evening close (`TillCloseWizard`, the reminder `TillCloseReminders`), the Kassenausfall (`Kassenausfall`), opening and closing the shop, closures and the
  week (`ShopHours`, `SupabaseShopBackend`), the menu, choices and
  ingredients and editing them (`Menu`, `MenuEditing`, `Allergens`, `DrinkVolume`, `PhotoCrop`),
  phone and walk-in orders (`PhoneOrder`), what the Kasse shows first (`Bestsellers`), the card tip and the Trinkgeld-Nachtrag (`TipPicker`), the caller's number and the
  address by SMS (`IncomingCalls`, `AddressRequests`), who hears about orders, the print
  stations and the address check (`Devices`), the alarm's rules
  (`AlarmPolicy`), Realtime (`OrdersRealtime`), printing
  (`SupabasePrintBackend`, `PrintStation`), and the check for a newer
  release and the download of its APK (`AppUpdate`).
- [`app/`](../app) — what only Android can do: the service and the boot
  receiver (`station/`), the call screening and the texts (`calls/`), the alarm's sound and screen (`alarm/`), the undo
  window (`queue/`), the BLE printer (`printer/`), the Keystore-sealed
  session (`security/`), handing a downloaded update to Android's installer
  (`update/`), and the screens (`ui/`).

The package is still `de.hamzabistro.printstation`: it is the application
id, and changing it would make the new app a second install beside the
old one instead of an update of it.

## Security

The app runs on devices that lie on a counter all evening and on phones in
pockets, so it gives away as little as it can:

- **Each person signs in with their own account**, the one they use on
  the website. What an account may do is decided by the database, exactly
  as for `/orders`: staff read and move orders (`is_staff()` and RLS), a
  print account reads only the new and accepted orders nobody has printed
  and prints them. A driver taken off the `staff` table can no longer read the
  queue and drops off the website's list at once.
- **The shop's tablet** needs a staff account to accept orders and ring,
  so it can read what `/orders` on that tablet could already read. Give it
  an account of its own, added to `staff` — not somebody's personal one,
  so it can be taken away without locking a person out — with an address
  that is not written down anywhere public and a long, random password.
- **No password on the device.** It is typed once and sent once; what is
  kept is the refresh token, sealed with AES-256-GCM under a key in the
  Android Keystore (StrongBox where there is one). Signing out ends the
  session on the server as well.
- **Nothing leaves in a backup**; backups and device transfer are off.
- **HTTPS only**, trusting Android's own certificate authorities and none a
  user or a profile added.
- **What shows where.** A lock screen and a notification show the order
  number, what to cook and the total — never a name, phone number or
  address. The app's screens may be screenshotted (the team asked for
  it), and ignore taps through other apps' overlays.
- **Least surface.** Nothing is exported but the launcher; the boot
  receiver and the "Stumm" receiver hear only the system and the app's own
  notification. Releases are minified with debug logging stripped, and
  logs never carry a token or anything about a customer.
- **Updates.** The app may ask Android to install an APK
  (`REQUEST_INSTALL_PACKAGES`), and uses that for one thing: **Installieren**
  on a newer release. It downloads that release's APK from GitHub over the
  same HTTPS, hands it over only when it carries this app's own id, and
  Android asks the person every time and installs it only when it is signed
  with the release key. So it can replace this app with a build of it from
  CI, and install nothing else.
- **The captcha.** The site's sign-in is behind Cloudflare Turnstile; the
  app shows the same widget in a WebView that cannot navigate or call into
  the app, wiped when it closes.
- **Supply chain.** Dependencies come only from the repository that owns
  their group, Dependabot proposes updates, and CI's actions are pinned to
  commits with a read-only token.

The Supabase URL, its publishable key and the Turnstile site key in
[`gradle.properties`](../gradle.properties) are the public values the website
ships in its own code; none of them is a secret.

**This repository and its releases are public**, and nothing above rests
on them being secret: anybody can read the code and install the APK, and
what they then get is decided by the database for the account they sign
in with. An account that is neither staff nor a print account is signed
straight out again. The release key and its password live only in the
repository's secrets, which pull requests from forks never see. Keep
account addresses, names and passwords out of the repository, its issues
and its releases — add people on the dashboard, as the site's README says.
