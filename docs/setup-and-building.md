# Setting it up and building

Moved here from the README unchanged.

## Setting it up

### 1. The server side (once)

In hamza-bistro-web:

1. Merge the branch with `20261001120000_staff_app_devices.sql`, so the
   website lists the app's devices. Without it the app works all the same
   — it rings, prints and moves orders — but the website does not know
   about it, and `/orders` keeps saying in red that nobody hears about
   orders once the phones' pushes are off.
2. For printing: `print-ticket` deployed — see "The Android print
   station" in the site's README.
3. The tablet's own account in `staff` (see Security), and each driver who
   uses the app with their own, as for `/orders`.
4. For opening and closing the shop from the app:
   `20261001150000_shop_hours.sql`. Without it the line above the queue is
   not shown, and everything else works as before.
5. For the address by SMS: `20261013170000_address_requests.sql`, and the
   site deployed with its `/a/…` page. Without it, **SMS an den Anrufer
   senden** says the server needs the update, and everything else works.

### 2. Each device

1. Install the APK: on the device, download `hamza-team-….apk` from the
   latest of the repository's
   [releases](https://github.com/asibkamalsada/hamza-bistro-android/releases/latest),
   open it and allow installing from that source when Android asks. A newer
   release installs the same way, over the old one — and over the old
   **Druckstation**, keeping its sign-in, printer and printing — or from
   the app itself (see "Newer versions").
2. Open **Hamza Team**. The first screen, **Gerät einrichten**, asks for
   everything at once, one after the other: notifications and "Geräte in
   der Nähe" (the printer's Bluetooth) in Android's own dialog, then
   **Hintergrundbetrieb**, then "Vollbild über dem Sperrbildschirm"
   (Android 14 and later, a settings page: switch it on and go back). Allow
   everything; once it is, the app goes on by itself. **Trotzdem weiter**
   skips what is still missing — it comes back at the next start for as
   long as the alarm lacks something (Bluetooth alone, on a driver's phone
   without a printer, does not bring it back), and the same can be fixed
   under **Einstellungen → Damit es klingelt**. On Samsung and Xiaomi also
   follow [dontkillmyapp.com](https://dontkillmyapp.com) for the model
   (Samsung: _Settings → Battery → Background usage limits → Never
   sleeping apps_, add Hamza Team; Xiaomi: _Autostart_ on and _Battery
   saver → No restrictions_), or those makers stop the app anyway.
3. Sign in (wait for the captcha's tick first). A staff account starts the
   shift with it: the device rings from then on, with nothing to switch.
4. Give the device a name ("Tablet", "Fahrer 1"), choose how it rings, and
   press **Probehören**.
5. Check under **Einstellungen → Wer von Bestellungen erfährt** (on this
   device or another): the device is there, "im Dienst seit …".
6. On a phone that had the installed `/orders` with pushes on, switch the
   pushes off there ("Dieses Gerät" on `/orders/settings`), or it hears
   about every order twice.

**The tablet** additionally, under **Einstellungen → Bondrucker**: switch
the printer on, **Drucker suchen**, tap the printer (`CY-BX58D-…`, allow
"Geräte in der Nähe"), **Testdruck**, and switch on **Jede Bestellung
drucken, sobald sie eingeht**. In Chrome on the same tablet, switch the
website's own "Jede Bestellung drucken" off: the printer takes one
connection at a time. **Tütenzettel nach jedem Bon** adds a strip for the
bag after each ticket. Leave the alarm on "Laut klingeln" and the shift on
for good; keep it plugged in; **Bildschirm anlassen** keeps the queue on
screen.

**A driver** will usually want **Einmal Bescheid geben** rather than the
loop, and to end the shift (**Im Dienst** off) at the end of the evening,
which takes the phone off the website's list at once.

After a reboot the service starts by itself once the device has been
unlocked for the first time — before that, Android keeps the app's
encrypted data locked.

### Newer versions

The app does not update itself unasked. It reads the latest release from
GitHub's API (unauthenticated: the repository is public) when the queue or
the settings are opened, at most once an hour, and once a day while on
shift; a release whose tag's run number (`v0.2.<run>`) is above the
installed `versionCode` shows **Update verfügbar: 0.2.… · Installieren** in
the drawer (☰, which gets a dot) and under **Einstellungen → App**.

**Installieren** downloads the APK in the app itself — the button says how
far it is — and opens Android's installer, which puts it over the old
version, keeping the sign-in and the printer. No browser is involved, so
none has to agree to download an APK. The first time, Android asks whether
Hamza Team may install apps: allow it and go back. Should the download fail,
**Im Browser laden** appears under the button and opens it in the browser
instead, as before.

A GitHub that does not answer changes nothing: the check and the download
run beside the queue and the alarm, never in their way, and only the
settings and the button say that they failed.

### Updating from the Druckstation

The app is the same application, signed with the same key, so the release
installs over it. A tablet signed in with a print account carries on
printing as before, after the update as after a reboot. The first time the
app is opened afterwards it finds out once whether the account is staff;
for a print account nothing changes on screen.

To make the shop's tablet the place orders are accepted: **Abmelden** (which
switches printing off and takes the station off the website's list),
sign in with the tablet's staff account (which starts the shift), and under
**Einstellungen → Bondrucker** switch **Jede Bestellung drucken, sobald
sie eingeht** on again — the printer stays chosen. The print account is then
no longer needed; delete its row in `print_accounts` (or the account).

## Building

The APK is built by CI ([`.github/workflows/android.yml`](../.github/workflows/android.yml))
for every pull request and every push to `main`: the debug APK is attached to
each run. A branch without a pull request is not built.

For the release APK, add the release key to the repository's secrets once:

| Secret                 | What                                |
| ---------------------- | ----------------------------------- |
| `HB_KEYSTORE_BASE64`   | the keystore, `base64 -w0 release.jks` |
| `HB_KEYSTORE_PASSWORD` | its password                        |
| `HB_KEY_ALIAS`         | the key's alias                     |
| `HB_KEY_PASSWORD`      | the key's password                  |

Every push to `main` — a merged pull request too — then builds a signed
release APK and publishes it as a GitHub release: tag `v0.2.<run>`, the APK
as `hamza-team-0.2.<run>.apk`, and the pull requests merged since the
release before as its notes. `<run>` is the workflow's run number, which is
also the APK's `versionCode`, so each release installs over the one before;
the device shows the same `0.2.<run>` under App info. The `0.2` is set in
[`app/build.gradle.kts`](../app/build.gradle.kts). Without the key, `main`
builds an unsigned APK that no device installs, publishes nothing, and says
so in a warning on the run.

Make the key once and keep it safe outside the repository — Android installs
an update only when it is signed with the same key:

```
keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 4096 \
  -validity 10000 -alias druckstation
```

Locally, with the Android SDK: `./gradlew :core:check :app:lintDebug
:app:assembleDebug`, or with the environment variables `HB_KEYSTORE_FILE`,
`HB_KEYSTORE_PASSWORD`, `HB_KEY_ALIAS` and `HB_KEY_PASSWORD` set,
`./gradlew :app:assembleRelease`.

`:core:check` is the core's tests and `:core:shrunkTest`, and needs no
Android SDK. The tests run the classes as compiled; the tablet runs them as
the release build's shrinker (R8) leaves them, renamed and moved out of
their packages. So `:core:shrunkTest` puts the core through that same
shrinker and runs [`core/src/shrunk`](../core/src/shrunk) from the result.
What can work as compiled and not once shrunk — a file looked for beside a
class, a class found by its name — is asked for in there, the way the app
asks: 0.2.159 passed every test and closed on opening, its street list
looked for in a package the class was no longer in.

Requirements: Android 12 or later; JDK 17+ to build.
