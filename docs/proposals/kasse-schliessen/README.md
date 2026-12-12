# Vorschlag: „Kasse schließen“ als geführter Dialog

Status: **entschieden und gebaut** (android#138). Die Entscheidungen des
Inhabers stehen unten unter „Entschieden“.

![Ablauf im Prototyp](ablauf.gif)

Zum Durchklicken: [`prototyp.html`](prototyp.html) im Browser öffnen, am besten in
Handybreite. Die Zahlen sind ausgedacht und es wird nichts gebucht. Der
Prototyp zeigt den Ablauf; die App selbst ist `TillCloseDialog.kt`, die Regeln
stehen in `core` (`TillCloseWizard`).

## Warum

Abends wird die Kasse oft nicht geschlossen. Heute läuft das so ab:

- „Kasse schließen“ liegt auf dem Kassenbuch-Bildschirm zwischen Kassensturz,
  Fahrern, S-POS-Karte, Schublade und dem Buchungsformular. Wer dort hinkommt,
  sieht vieles auf einmal und weiß nicht, wo er anfangen soll.
- Der Knopf öffnet kein eigenes Fenster. Er klappt nur ein Formular im langen
  Bildschirm auf. Wer wegscrollt oder zurück drückt, ist raus, und die Kasse
  bleibt offen.
- Den S-POS-Abgleich kann man überspringen: Die Karte sagt selbst „Eine
  Differenz hält das Schließen nicht auf“. Die Datenbank prüft ihn auch nicht
  (`cash_book_close` liest `card_reports` nicht).
  **S-POS muss also heute *nicht* gezählt werden, damit die Kasse schließt.**
- Ein noch offener Verkauf fällt erst auf, wenn man „Kasse schließen“ drückt
  (Fehler HB548), also nach dem Zählen.

## Der Vorschlag

Ein Tipp auf „Kasse schließen“ öffnet einen **Dialog über den ganzen Bildschirm**.
Tippen daneben schließt ihn nicht. Zurück oder ✕ fragt erst: „Abbrechen? Die
Kasse bleibt dann offen.“ Man geht vier Schritte nacheinander durch, und
„Weiter“ ist gesperrt, solange der Schritt nicht erledigt ist.

```mermaid
flowchart TD
    A([Tipp auf „Kasse schließen“]) --> S1

    subgraph S1 [1 · Vor dem Zählen]
        S1a{Verkauf noch offen?}
        S1a -- ja --> S1b[Verkauf anzeigen:<br/>in der Kasse abschließen oder abbrechen] --> S1a
        S1a -- nein --> S1c{Hat ein Fahrer<br/>noch Bargeld?}
        S1c -- ja --> S1d[Pro Fahrer: „Abgegeben“<br/>oder „Noch unterwegs“ → Notiz] --> S1e
        S1c -- nein --> S1e[Weiter]
    end

    S1 --> S2
    subgraph S2 [2 · S-POS-Abgleich]
        S2a[Pro S-POS-Handy mit Kartenumsatz heute:<br/>Tagessumme aus „Transaktionen“ eintippen] --> S2b{Gleich wie Kasse?}
        S2b -- ja --> S2c[✓ stimmt]
        S2b -- nein --> S2d[Differenz + Prüfliste<br/>„Differenz gesehen“ abhaken<br/>ab 20 € mit Kommentar]
        S2a -. Handy nicht da .-> S2e[Grund Pflicht → Notiz]
        S2c & S2d & S2e --> S2f[Weiter erst, wenn jedes Handy erledigt ist]
    end

    S2 --> S3
    subgraph S3 [3 · Bargeld zählen]
        S3a[Erwartet steht da,<br/>Feld ist leer] --> S3b{Differenz?}
        S3b -- unter 5 € --> S3e[Weiter]
        S3b -- ab 5 € --> S3c[„Nochmal zählen“ oder „Stimmt so“]
        S3c -- ab 20 € --> S3d[Kommentar Pflicht] --> S3e
        S3c -- unter 20 € --> S3e
    end

    S3 --> S4
    subgraph S4 [4 · Tresor]
        S4a[In den Tresor: alles über dem Wechselgeld<br/>vorausgefüllt, änderbar] --> S4b[Zusammenfassung:<br/>S-POS, gezählt, Differenz, Tresor, Schublade]
    end

    S4 --> B[„Lege 327,30 € in den Tresor“<br/>cash_book_close wie bisher]
    B --> C([Fertig: „Jetzt 327,30 € in den Tresor legen“])

    X[✕ / Zurück] -.-> Y{Wirklich abbrechen?<br/>Kasse bleibt offen}
    Y -- nein --> S1
```

### Was sich für die Jungs ändert

| Heute | Neu |
|---|---|
| Langer Bildschirm, Formular irgendwo dazwischen | Ein Schritt pro Bildschirm, großer „Weiter“-Knopf unten |
| S-POS freiwillig | S-POS-Abgleich Pflicht: Für jedes Handy mit Kartenumsatz eine Summe, oder „Handy nicht da“ mit Grund |
| Offener Verkauf fällt erst am Ende auf (HB548) | Wird in Schritt 1 geprüft, vor dem Zählen |
| Fahrer-Bargeld nur als Hinweistext | Pro Fahrer „Abgegeben“ oder „Noch unterwegs“, sonst geht es nicht weiter |
| Differenz beim Zählen ohne Folgen | Ab 5 € „Nochmal zählen“ oder „Stimmt so“, ab 20 € ein Kommentar |
| Tresorbetrag als zweites Eingabefeld | Großer vorausgefüllter Betrag; „anderer Betrag“ nur auf Wunsch |
| Danach nur „Kasse geschlossen.“ | Der Knopf heißt „Lege 327,30 € in den Tresor“. So weiß jeder, was zu tun ist |

## Entschieden (Inhaber)

- **S-POS-Abgleich ist Pflicht, aber nur in der App.** Die Datenbank prüft ihn
  nicht (`cash_book_close` bleibt, wie es ist). Pflicht ist er für jedes
  S-POS-Handy mit Kartenumsatz heute.
- **„Handy nicht da“** geht, aber nur mit Grund. Der Grund kommt in die
  Notiz der Zählung; eine neue Spalte braucht es dafür nicht.
- **Das Feld je Handy** ist nur mit der letzten Eingabe für dieses Handy von
  heute vorausgefüllt, nie mit dem Betrag der Kasse.
- **Jede Differenz** wird abgehakt („Differenz gesehen“), ab 20 € mit
  Kommentar.
- **Kein blindes Zählen**: Die erwartete Summe steht da, das Feld ist aber
  leer. Ab 5 € Differenz fragt der Dialog „Nochmal zählen“ oder „Stimmt
  so“, ab 20 € braucht es einen Kommentar.
- **Fahrer noch unterwegs**: geht, der Dialog schreibt es selbst in die
  Notiz der Zählung.
- **Tresor**: vorausgefüllt mit allem über dem Wechselgeld (was der letzte
  Abschluss in der Kasse ließ, sonst 85 €), änderbar.
- **Nach „Wieder öffnen“** läuft der ganze Dialog wieder.
- **Erinnerung am Abend**: Benachrichtigung, deren Tipp diesen Dialog
  öffnet, kommt als eigene PR.
- **Web (/orders)**: Das Schließen bleibt in der App.

## Wie es gebaut ist

- Keine Datenbankänderung. Am Ende ruft der Dialog dasselbe
  `cash_book_close(id, counted, to_safe)` wie bisher. Die Close-ID entsteht
  beim Öffnen des Dialogs, also bucht ein doppelter Tipp weiterhin nur
  einmal.
- **Die Notiz**: `cash_book_close` nimmt keine Notiz. Gibt es etwas zu
  sagen (Fahrer unterwegs, Handy übersprungen, Differenzen, Kommentare),
  bucht der Dialog direkt davor eine Zählung mit dieser Notiz
  (`cash_book_add`, Art `count`, derselbe Betrag). Die Zählung des
  Abschlusses zeigt dann 0,00 € Differenz; die Differenz steht bei der
  Zählung mit der Notiz im Kassenbuch.
- `core`: `TillCloseWizard`, eine Zustandsmaschine (Schritt, was ihn sperrt,
  Weiter erlaubt?, die Notiz), mit JVM-Tests (`TillCloseWizardTest`).
- `app`: `TillCloseDialog.kt` als `Dialog(usePlatformDefaultWidth = false,
  dismissOnClickOutside = false)` mit `BackHandler` → Abbrechen-Rückfrage.
  `CloseForm` in `KassenbuchScreen.kt` ist weg. Prüfliste und Hinweise kommen
  aus `CardReconcilePane.kt`. Gespeichert wird mit `card_report_add` wie
  bisher.
- Strings auf Deutsch und Englisch. „Tagesabgleich S-POS“ / „Card check“
  heißt jetzt überall „S-POS-Abgleich“ / „S-POS check“.

## Nicht in diesem Schritt

- Eine Zählhilfe (Scheine × Anzahl) aus dem ersten Entwurf.
- Die Benachrichtigung am Abend (eigene PR).
