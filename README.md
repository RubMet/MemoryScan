# MemoryScan

Android-App, die Papierfotos mit der Handykamera einscannt, automatisch zuschneidet und als JPG speichert.
Alles passiert auf dem Gerät, die App hat keine Internetberechtigung.

- **Einzelfoto scannen:** aufnehmen, Ecken und Farben anpassen, speichern.
- **Massenscan:** Foto für Foto aufnehmen, die Verarbeitung läuft im Hintergrund. Mit "Auto" löst die App selbst aus.
  Neben dem Auslöser steht das letzte Ergebnis, ein Tipp darauf zeigt es groß, zum Behalten oder Verwerfen.
- **Farben automatisch:** entfernt Farbstiche, zum Beispiel durch Lampenlicht, und frischt blasse Fotos auf.
- **Album und Jahr:** gelten für alle folgenden Scans. Alben sind Unterordner des Speicherorts, und mit dem Jahr
  erscheinen die Fotos in Foto-Apps zur richtigen Zeit. Ohne Monat wird Januar eingetragen.
- **Gescannte Bilder:** nach Album filtern, vergrößern, drehen, teilen, löschen, nachbearbeiten.
  Bilder ohne sicher erkannte Kanten sind mit "Zuschnitt prüfen" markiert.
- **Einstellungen:** Speicherort (Standard `Pictures/MemoryScan`), Farbautomatik, Ton beim automatischen Auslösen und
  Standardwerte der Kamera.

## Installieren

Benötigt Android 11 oder neuer auf einem Handy mit 64-Bit-ARM-Prozessor (praktisch alle aktuellen Geräte).

1. Auf dem Handy unter [Releases](https://github.com/RubMet/MemoryScan/releases/latest) die APK herunterladen und öffnen.
2. Beim ersten Mal fragt Android, ob der Browser Apps installieren darf. Das für die Installation erlauben.

Updates werden genauso installiert, Einstellungen und Bilder bleiben erhalten.

## Tipps zum Scannen

- Einfarbiger Untergrund, der sich vom Foto abhebt. Auf stark gemasertem Holz irrt sich die Kantenerkennung öfter.
- Rundherum etwas Untergrund im Bild lassen. "Auto" löst nur aus, wenn das ganze Foto zu sehen ist.
- Gleichmäßiges Licht. Blitz und Lampen können auf glänzenden Fotos spiegeln.

## Bauen

Voraussetzung ist Android Studio mit eingerichtetem SDK. Den Ordner in Android Studio öffnen, Handy anschließen
und auf "Run" klicken. Im Terminal:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew installDebug                # bauen und aufs Handy bringen
.\gradlew testDebugUnitTest           # Tests auf dem PC
.\gradlew connectedDebugAndroidTest   # Tests auf dem Handy
```

Der Entwicklungsstand heißt auf dem Handy "MemoryScan Debug" und lässt sich neben der veröffentlichten App
installieren. `connectedDebugAndroidTest` deinstalliert ihn danach wieder, gespeicherte Bilder bleiben.

`.\gradlew assembleRelease` baut die veröffentlichte Version. Signiert wird sie nur, wenn im Projektordner eine
`keystore.properties` mit `storeFile`, `storePassword`, `keyAlias` und `keyPassword` liegt.

## Aufbau

| Paket | Inhalt |
|---|---|
| `scan` | Kantenerkennung, Zuschnitt, Farben, automatisches Auslösen, Hintergrundverarbeitung |
| `data` | Einstellungen, Datenbank der offenen Scans, Dateizugriff |
| `ui` | Bildschirme |

Die Schwellwerte der Kantenerkennung stehen in `scan/PhotoDetector.kt` und `scan/Quad.kt` (`Detection.CONFIDENT`),
die des automatischen Auslösens in `scan/AutoCapture.kt`, die der Farbautomatik in `scan/AutoColor.kt`.

## Lizenz

[MIT](LICENSE)
