# Vorschlag: „Kasse schließen“ als geführter Dialog

Status: **Vorschlag**, noch kein App-Code. Erst nach dem OK des Inhabers wird er gebaut.

![Ablauf im Prototyp](ablauf.gif)

Zum Durchklicken: [`prototyp.html`](prototyp.html) im Browser öffnen, am besten in
Handybreite. Die Zahlen sind ausgedacht und es wird nichts gebucht.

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
- Die erwartete Summe steht schon vor dem Zählen da. Dann wird leicht nur
  abgeschrieben statt gezählt.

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
        S1a -- ja --> S1b[Verkauf anzeigen:<br/>abschließen oder abbrechen] --> S1a
        S1a -- nein --> S1c{Hat ein Fahrer<br/>noch Bargeld?}
        S1c -- ja --> S1d[Pro Fahrer abhaken:<br/>„Abgegeben, liegt in der Schublade“] --> S1e
        S1c -- nein --> S1e[Weiter]
    end

    S1 --> S2
    subgraph S2 [2 · Kartenzahlungen S-POS]
        S2a[Pro S-POS-Handy mit Umsatz:<br/>Tagessumme aus „Transaktionen“ eintippen] --> S2b{Gleich wie Kasse?}
        S2b -- ja --> S2c[✓ stimmt]
        S2b -- nein --> S2d[Differenz + Prüfliste zeigen<br/>„Differenz gesehen“ abhaken]
        S2a -. Handy nicht da .-> S2e[Grund angeben<br/>→ später im Kassensturz nachtragen]
        S2c & S2d & S2e --> S2f[Weiter erst, wenn jedes Handy erledigt ist]
    end

    S2 --> S3
    subgraph S3 [3 · Bargeld zählen]
        S3a[Gezählt eintippen<br/>oder Zählhilfe: Scheine/Münzen] --> S3b[Erst jetzt: erwartet + Differenz]
    end

    S3 --> S4
    subgraph S4 [4 · Tresor und prüfen]
        S4a[In den Tresor: alles über 85 €<br/>vorausgefüllt, änderbar] --> S4b[Zusammenfassung:<br/>S-POS, gezählt, Differenz, Tresor, Schublade]
    end

    S4 --> B[„Kasse jetzt schließen“<br/>cash_book_close wie heute]
    B --> C([Fertig: „Lege 327,30 € in den Tresor“])

    X[✕ / Zurück] -.-> Y{Wirklich abbrechen?<br/>Kasse bleibt offen}
    Y -- nein --> S1
```

### Was sich für die Jungs ändert

| Heute | Neu |
|---|---|
| Langer Bildschirm, Formular irgendwo dazwischen | Ein Schritt pro Bildschirm, großer „Weiter“-Knopf unten |
| S-POS freiwillig | S-POS Pflicht: Für jedes Handy mit Umsatz muss eine Summe eingetippt werden |
| Offener Verkauf fällt erst am Ende auf (HB548) | Wird in Schritt 1 geprüft, vor dem Zählen |
| Fahrer-Bargeld nur als Hinweistext | Abhaken pro Fahrer, sonst geht es nicht weiter |
| Erwartete Summe steht vor dem Zählen da | „Blind“ zählen: Erwartet und Differenz kommen erst nach dem Eintippen |
| Ein Feld für die Gesamtsumme | Dazu eine Zählhilfe (Scheine × Anzahl), sie rechnet selbst |
| Tresorbetrag als zweites Eingabefeld | Großer vorausgefüllter Betrag; „anderer Betrag“ nur auf Wunsch |
| Danach nur „Kasse geschlossen.“ | „Lege 327,30 € in den Tresor.“ So weiß jeder, was zu tun ist |

## Zu entscheiden (Inhaber)

1. **S-POS Pflicht nur in der App, oder auch in der Datenbank?**
   Empfehlung: zuerst **nur in der App**. Wenn die Datenbank es verlangt und
   ein S-POS-Handy leer oder kaputt ist, kann niemand schließen. Der Tag bliebe
   offen, und das ist schlimmer als ein fehlender Abgleich. Wenn der Dialog
   sich bewährt, kann `cash_book_close` es später auch verlangen (eine
   Web-PR mit neuem HB-Code, Ausnahme „Handy nicht da“ mit Grund).
2. **„Handy nicht da“**: Darf man ein Handy überspringen? Vorschlag: ja, aber
   nur mit Grund. Die Summe wird dann im Kassensturz nachgetragen
   (`card_report_add` nimmt bis zu 7 Tage zurück). Der Grund braucht eine
   Spalte in `card_reports` (Web-PR). Ohne sie gibt es diese Ausnahme erstmal
   nicht.
3. **Blind zählen**: Soll die erwartete Summe vor dem Zählen versteckt sein?
   Empfehlung: ja.
4. **Erinnerung am Abend**: Ist die Kasse zur Schließzeit noch offen, kommt
   eine Benachrichtigung mit Knopf, die direkt diesen Dialog öffnet. Das wäre
   ein eigener Folgeschritt.
5. **Web (/orders)**: Gleicher Dialog auch dort, oder bleibt das Schließen in
   der App? Empfehlung: nur die App. Dort sind die S-POS-Handys und der Abgleich.

## Wie es gebaut würde (nach OK)

- Keine Datenbankänderung für Punkt 1 („nur App“) und 3. Der Dialog ruft am
  Ende dasselbe `cash_book_close(id, counted, to_safe)` wie heute. Die
  Close-ID entsteht beim Öffnen des Dialogs, also bucht ein doppelter Tipp
  weiterhin nur einmal.
- `core`: eine kleine Zustandsmaschine `TillCloseWizard` (Schritt, was ihn
  sperrt, Weiter erlaubt?). Sie nutzt `CounterSales.openSales()`,
  `CashUp.drivers[].cash`, `CardReconcile` und `Kassenbuch.closeAllowed`,
  mit JVM-Tests pro Schritt.
- `app`: `TillCloseDialog.kt` als `Dialog(usePlatformDefaultWidth = false,
  dismissOnClickOutside = false)` mit `BackHandler` → Abbrechen-Rückfrage.
  `CloseForm` in `KassenbuchScreen.kt` fällt weg, und „Kasse schließen“
  öffnet stattdessen den Dialog. Die S-POS-Zeilen kommen aus
  `CardReconcilePane.kt` (`PhoneLine`, Prüfliste).
- Strings auf Deutsch und Englisch wie bisher.
