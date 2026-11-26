# Partybörse

Die Live-Börse über euren Partyabend – im Look einer TV-Quizshow.
Auf einem Spielbrett liegen verdeckte Ereignisse („Jemand verschüttet ein Getränk“, „Tom singt laut mit“).
Aufgedeckte Ereignisse werden zu Aktien: Alle handeln den ganzen Abend mit JA- und NEIN-Aktien,
und wenn ein Ereignis wirklich passiert, zahlt die Aktie aus.

**Nur der Gastgeber installiert die App.** Alle anderen scannen einen QR-Code und spielen im Handy-Browser – ohne Konto, ohne Internet.

---

## 1. App installieren (Android, ab Android 8)

1. Auf dem Handy die neueste APK laden: **Releases → „Partybörse – neueste Version“ → `partyboerse.apk`**
   (direkter Link: `https://github.com/<dein-name>/partyboerse/releases/latest/download/partyboerse.apk`)
2. Datei öffnen. Android fragt einmal, ob der Browser „unbekannte Apps installieren“ darf → erlauben.
3. Partybörse öffnen und Benachrichtigungen erlauben (dann siehst du, dass die Party läuft).

Neue Versionen lassen sich einfach drüber installieren – der Spielstand bleibt erhalten.

## 2. Party starten

1. **WLAN** einschalten – alle Gäste müssen im selben WLAN sein.
   Kein WLAN oder Gäste-WLAN, das Geräte voneinander abschirmt? → **Hotspot** am Gastgeber-Handy einschalten und alle verbinden sich damit (das klappt auch ganz ohne Internet).
2. Partybörse öffnen. Du siehst die Gastgeber-Ansicht mit QR-Code.
3. **Brett auf den Fernseher:** Die angezeigte Brett-Adresse (z. B. `http://192.168.178.24:8080/board`) in einem Browser auf Smart-TV, Laptop oder Tablet öffnen – oder per Bildschirm-Spiegelung. Einmal „Ton an“ tippen.
   Alternativ: „Brett hier zeigen“ auf dem Gastgeber-Handy (quer halten).
4. Gäste scannen den QR-Code, geben ihren Namen ein – fertig. Wer selbst mitspielen will: „Selbst mitspielen“ öffnet die Spieler-Seite im Browser.
5. In der Lobby können alle bis zu 3 **eigene Ereignisse** einreichen. Du gibst sie frei – sie landen in der Spalte „Eure Ereignisse“.
6. Einstellungen prüfen (Dauer, Startkapital, Takt, Familienmodus) und **„Börse eröffnen!“**.

## 3. So wird gespielt

- **Börsenglocke:** Alle 10 Minuten (einstellbar) darf der Spieler mit dem *kleinsten Vermögen* eine Kachel wählen. Höhere Werte = seltenere Ereignisse. Der Wähler hat 15 Sekunden **Erstkaufrecht**.
- **Handeln:** JA-Aktie = „passiert“, NEIN-Aktie = „passiert nicht“. Der Kurs (1–99) zeigt, wie wahrscheinlich die Gruppe es gerade findet. Jede richtige Aktie zahlt **100 PT**. Höchstens 25 Aktien pro Seite und Ereignis.
- **Kein Insiderhandel:** Wer selbst im Ereignis vorkommt, darf darauf nicht handeln. Provozieren ist erlaubt!
- **„Ist passiert!“:** Wer etwas sieht, meldet es. Alle anderen stimmen 30 Sekunden ab (mind. 50 % Ja und mind. 2 Ja-Stimmen). Falsche Meldung kostet 20 PT. Bei Gleichstand entscheidet der Gastgeber. Während einer Abstimmung ist diese Aktie kurz eingefroren.
- **Sonderkacheln:** 2× *Doppel-Dividende* (zahlt 200 statt 100) und 1× *Börsencrash* (alle JA-Kurse einer Kategorie fallen um 20).
- **Eilmeldungen:** Springt ein Kurs um mehr als 15 Punkte in 2 Minuten, gibt's eine Eilmeldung auf dem Brett.
- **Schlussglocke:** 10 Minuten vor Ende schließt der Handel. Alles Offene gilt als *nicht passiert* – NEIN zahlt aus.
- **Finale Wette:** Der Gastgeber stellt eine letzte Frage („Wer geht als Letztes nach Hause?“). Alle setzen geheim einen Teil ihres Vermögens. Richtig = Einsatz verdoppelt, falsch = weg. Aufgelöst wird vom letzten zum ersten Platz.
- **Endstand** mit Podest und Auszeichnungen: Börsenhai, Größter Crash, Prophet, Gerüchteküche.

Gastgeber-Werkzeuge während des Spiels: Glocke sofort läuten, Pause, Ereignis direkt als „passiert“/„nicht passiert“ abrechnen, Ereignis streichen (alle bekommen ihren Einsatz zurück), Spieler umbenennen/entfernen, Handel vorzeitig schließen.

## 4. Häufige Probleme

| Problem | Lösung |
|---|---|
| Gäste kommen nicht auf die Seite | Sind alle im selben WLAN? Viele Gäste-/Hotel-WLANs blockieren Geräte untereinander → Hotspot am Gastgeber-Handy nutzen. |
| Mehrere Netzwerke (WLAN + Hotspot) | In der Gastgeber-Ansicht unter „Netzwerk wählen“ das richtige antippen – QR-Code ändert sich sofort. |
| Kein Ton am Brett | Einmal auf „Ton an“ tippen (Browser erlauben Ton erst nach einem Tipp). |
| Party stoppt, wenn der Bildschirm aus ist | In den Android-Einstellungen bei Partybörse „Akku → Nicht optimieren / Uneingeschränkt“ wählen. Die App hält WLAN und Server eigentlich wach, manche Hersteller (Xiaomi, Huawei, Samsung) sind aber streng. |
| Handy-Browser hat die Verbindung verloren | Seite einfach neu laden – man ist automatisch wieder drin, nichts geht verloren. |
| App abgestürzt / neu gestartet | Wieder öffnen – die Party läuft genau dort weiter (Spielstand wird laufend gespeichert). |
| Party ganz beenden | Benachrichtigung „Partybörse läuft“ → „Party beenden“. |

---

## 5. Technik

- **Android-App (Java, ohne Zusatz-Bibliotheken):** `MainActivity` zeigt die Gastgeber-Seite in einer WebView, `PartyService` läuft als Vordergrund-Dienst mit Wake-Lock und WLAN-Lock.
- **Server (`core/`, reines Java):** eigener schlanker HTTP- und WebSocket-Server auf Port 8080. Der Server ist die einzige Wahrheit – Handys schicken nur Aktionen. Alles läuft auf einem einzigen Spiel-Thread, dadurch gibt es keine Wettläufe bei gleichzeitigen Käufen. Spielstand als JSON (`spielstand.json`), atomar gespeichert.
- **Markt:** LMSR-Marktmacher (`Market.java`). Kosten `C = b·ln(e^(qJ/b) + e^(qN/b))`, Kauf kostet `(C nachher − C vorher) · 100` PT (aufgerundet), Verkauf abgerundet. Liquidität `b` in Aktien, Standard 20 (in den Einstellungen 8–60).
- **Oberflächen (`assets/web/`):** Brett, Spieler und Gastgeber als schlanke Webseiten ohne Frameworks, alles offline. Klänge werden live mit WebAudio erzeugt. QR-Codes erzeugt der Server selbst (`Qr.java`).
- **Ereignisse:** `assets/web/events.json` – 150 Ereignisse in 6 Kategorien mit Seltenheit (100–500), Familienmodus-Kennzeichen und Platzhaltern `{Spieler}`/`{Spieler2}`. Einfach erweiterbar.
- **Schriften:** Anton und Inter (beide SIL Open Font License, Lizenzen in `assets/web/fonts/`), auf die benötigten Zeichen verkleinert.

### Ohne Android testen (am PC)

```bash
javac -encoding UTF-8 -d out app/src/main/java/de/partyboerse/core/*.java
java -cp out de.partyboerse.core.DesktopMain app/src/main/assets /tmp/partyboerse
```
Dann `http://127.0.0.1:8080/board` und die ausgegebene Gastgeber-Adresse öffnen.

Tests der Spiellogik:
```bash
javac -encoding UTF-8 -d out app/src/main/java/de/partyboerse/core/*.java app/src/test/java/de/partyboerse/core/GameTestSuite.java
java -cp out de.partyboerse.core.GameTestSuite
```

### APK bauen

- **Automatisch:** Jeder Push auf `main` baut über GitHub Actions die APK, führt die Tests aus und stellt sie unter Releases → „neueste“ bereit.
- **Selbst:** In Android Studio öffnen oder `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- **Signierung:** Die APK ist mit dem *öffentlichen Debug-Schlüssel* (`app/debug.keystore`, Passwort `android`) signiert, damit sich jede neue Version über die alte installieren lässt. Für einen Play-Store-Upload einen eigenen Schlüssel anlegen:
  `keytool -genkeypair -keystore meinschluessel.jks -alias partyboerse -keyalg RSA -keysize 2048 -validity 10000`
  und in `app/build.gradle` unter `signingConfigs` eintragen (Schlüssel **nicht** ins Repository legen).
