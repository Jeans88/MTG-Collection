# MTG Collection (Android-APK)

Eigenständige native Android-App (Java, Material 3) zum Scannen von
Magic: The Gathering-Karten: Kamera einmal starten, Karte in den Rahmen
halten, Erkennung läuft automatisch (ML Kit OCR auf dem Gerät + Scryfall-API
für genaue Edition, Bild, Set-Symbol und Cardmarket-EUR-Preis).
Sammlung lokal auf dem Handy, Drei-Zustände-Farbfilter
(einschließen/ausschließen/neutral, Farbidentität), Export als
Moxfield-CSV oder Textliste.

## Bauen
In dieser Umgebung kann der Gradle-Daemon nicht laufen (Java-Loopback-Sockets
sind blockiert), deshalb baut `tools/build_apk.py` die APK manuell und offline
mit aapt2/javac/d8/zipalign/apksigner aus dem lokalen Maven-Repo in
`~/workspace/toolchain/maven-repo` (befüllt per `toolchain/resolve.py`).
Die Gradle-Dateien liegen bei und funktionieren in einer normalen Umgebung.

    python3 tools/build_apk.py

Ergebnis: `build/manual/MTG-Collection-v1-36.apk` (Debug-signiert).
Manasymbole: originale Scryfall-Symbology-SVGs, per
`tools/make_symbols.py` in VectorDrawables konvertiert.

## v1.1 (Crash-Fix + Google Drive)
v1.0 stürzte beim Start sofort ab: Der manuelle Build ließ mehrere
Laufzeit-Bibliotheken weg (collection-jvm statt des leeren
collection-Stubs, core-common, constraintlayout-core/-solver,
vectordrawable-animated, camera-video, firebase-encoders, gson,
kotlinx-coroutines), die schon die AndroidX-/ML-Kit-Provider beim
App-Start brauchen (NoClassDefFoundError). v1.1 bindet sie alle ein,
fängt Kamera-/ML-Kit-Fehler ab und zeigt einen eventuellen Absturz
beim nächsten Start in der App an.

Google Drive ohne Account/OAuth: Über ACTION_OPEN_DOCUMENT_TREE
wählt der Nutzer einmal einen Ordner in seinem Drive; die App
speichert dort nach jeder Änderung automatisch magic-sammlung.json
(DriveBackup.java) und kann sie wieder laden.

## v1.2 (Datenverlust-Fix beim Drive-Verbinden)
v1.1 schrieb beim Verbinden eines Drive-Ordners sofort eine Sicherung
und überschrieb damit eine dort schon liegende magic-sammlung.json –
auf einem neuen Handy (leere Sammlung) wäre genau die Sicherung
zerstört worden, die wiederhergestellt werden sollte. v1.2 blockiert
beim Ordnerwählen zuerst alle Sicherungsschreibzugriffe (persistent,
überlebt Neustarts) und prüft den Ordner: keine Sicherung → erste
Sicherung wie bisher; Sicherung vorhanden + Sammlung leer → laden,
Drive-Datei bleibt unangetastet; Sicherung vorhanden + Sammlung nicht
leer → Dialog mit Kartenanzahl/Datum beider Stände (Drive laden /
Handy behalten / Abbrechen = nichts ändern, Autosicherung pausiert);
Prüffehler → nichts schreiben, pausiert bleiben. Manuelles Sichern
oder Laden hebt die Pause als ausdrückliche Entscheidung auf.

## v1.3 (Regex-Crash in der Detailansicht)
Jens meldete per Screenshot der Crash-Anzeige: Beim Antippen einer
Karte in der Sammlung stürzte die App ab
(PatternSyntaxException in Ui.addManaSymbols). Ursache: Androids
ICU-Regex-Engine verlangt, dass auch die schließende geschweifte
Klammer escaped wird – "\\{[^}]+}" kompiliert auf Desktop-Java,
wirft auf Android aber eine Exception; korrekt ist "\\{[^}]+\\}".
Mit der System-ICU-Bibliothek nachgestellt (altes Muster schlägt
fehl, neues findet {2}, {U}, {G/W}, {T} usw.) und alle übrigen
Regex-Muster im App-Code (ScanActivity, SetIconView, Ui) gegen ICU
geprüft – alle kompilieren. addManaSymbols und das neue
Ui.setManaText (Manasymbole jetzt auch inline im Kartentext)
fangen Fehler ab und zeigen dann den Text ohne Symbole statt
abzustürzen. Gradle-Daemon scheiterte erneut („Could not receive
a message from the daemon“), daher wieder manueller Offline-Build.
Verifiziert: Version 1.3/Code 4, gleiches Paket, gleiche
Debug-Signatur wie 1.2, nur Kamera+Internet, neues Muster im Dex,
Dex-Scan wie 1.2 (nur Annotations-Klassen + Android-Runtime-
Klassen libcore/xmlpull fehlen). Nicht auf echtem Gerät getestet.

## v1.4 (Magic-Logo in der Kopfzeile)
Auf Jens' Wunsch stehen oben statt der fünf Manasymbole der
MAGIC-Schriftzug und darunter kleiner „Sammlung“ (gesperrt, Gold).
Logo: originales Magic: The Gathering-Logo von Wikimedia Commons
(File:Magicthegathering-logo.svg, PNG-Rendering), der Zusatz
„The Gathering“ entfernt, damit „Sammlung“ an seiner Stelle steht;
als drawable-nodpi/magic_logo.png eingebettet, auf dem dunklen
Hintergrund gut lesbar. Farb-Filter unverändert. Gleicher Stand in
der Web-App. Verifiziert: Version 1.4/Code 5, gleiches Paket, gleiche
Debug-Signatur wie 1.3, nur Kamera+Internet, zipalign OK, Dex-Scan:
nur 7 fehlende Annotations-Klassen. Nicht auf echtem Gerät getestet.

## v1.5 (Scan-Tempo)
Jens: Scannen viel zu langsam, mehr als doppelt so schnell, ohne
Fehler. Zeitfresser waren: jeder Frame wurde komplett als NV21
kopiert, als JPEG komprimiert, dekodiert, rotiert und zugeschnitten,
bevor OCR lief; Throttle 320 ms; Scryfall-Anfragen liefen
nacheinander (im Fallback bis zu sechs), ohne Cache, Timeout 8 s;
die noch gehaltene, schon hinzugefügte Karte löste bei jedem
OCR-Durchlauf erneut einen Lookup aus.
Neu: Anwesenheits-Check direkt auf der Y-Ebene (Sampling, kein
Bitmap); nur der Kartenbereich wird als NV21 ausgeschnitten und
direkt an ML Kit gegeben (kein JPEG, kein Dekodieren, keine
Bitmap-Rotation; OCR-Eingabe unverändert groß, gleiche
Genauigkeit); Throttle 90 ms, Wiederbewaffnung nach 400 ms
Abwesenheit; Set+Nummer- und Namens-Lookup parallel, exakte
Edition gewinnt nur bei übereinstimmendem Namen (strenger als
vorher); deutscher und Fuzzy-Namens-Lookup parallel; Ergebnis-
Cache; gzip; Timeout 4 s; TLS-Warm-up beim Öffnen des Scanners;
gehaltene Karte wird ohne Netzwerk verworfen. Verifiziert:
Version 1.5/Code 6, gleiches Paket, gleiche Debug-Signatur wie
1.4, nur Kamera+Internet, zipalign OK, Dex-Scan nur 7 fehlende
Annotations-Klassen. Nicht auf echtem Gerät getestet.
Design dazu (Jens, 19.12.2026): Suchen-Button ohne Lupe-Emoji,
alle Buttons beider Reihen einheitlich 48 dp hoch; im Suchen-
Button das echte Enttap-Symbol {Q} (18 dp). App-Icon neu:
goldenes Planeswalker-Symbol {PW} (originales Scryfall-Sprite)
auf dunklem Grund statt der fünf Farb-Punkte, adaptives Icon
plus alle Mipmap-Größen und runde Variante.

## v1.6 (Button-Texte vollständig + Sync-Schutz)
Jens meldete abgeschnittene Button-Texte. Ursache: MaterialButton-
Standard-Padding 24 dp links/rechts ließ bei ~105 dp Buttonbreite
(360-dp-Handy, drei Buttons pro Reihe) nur ~57 dp für den Text.
Neu für alle sechs Buttons beider Reihen (activity_main): Höhe
einheitlich 56 dp (vorher 48), Padding links/rechts 6 dp, oben/
unten 4 dp, insetTop/Bottom 0, Schrift 13 sp mit AutoSize
(10–13 sp), maxLines 2, kein Ellipsize; Suchen-Icon {Q} bleibt
18 dp, iconPadding 4 dp. Drive-Texte zweizeilig und ohne
Wolken-Emoji („Drive / verbinden“, „In Drive / sichern“,
„Aus Drive / laden“), Sortier-Button startet mit „Neueste“ wie
im Code. Scannen-FAB 15 sp/minHeight 56 dp; Scan-Buttons
(✕/🔦 52×48 dp, „Jetzt erkennen (manuell)“ 52 dp hoch, AutoSize
11–14 sp, maxLines 2); Detail-Buttons (−/+/„Karte löschen“)
per sizeDetailButton mit 8/4-dp-Padding, minHeight 48 dp,
maxLines 2. item_card hat keine Buttons; AlertDialog-Buttons
stapeln bei Platzmangel (AppCompat), Texte bleiben vollständig.
Keine Funktionsänderung, Scan-Tempo/Kopfzeile/Farb-Filter
unangetastet.

Sync-Sicherheit: Lücke gefunden und geschlossen. Bisher schrieb
die automatische Sicherung nach jeder Änderung blind über die
Drive-Datei – eine neuere Sicherung eines anderen Geräts oder
eine volle Sicherung bei leerer lokaler Sammlung (z. B. defekte
collection.json) wäre überschrieben worden. backup() liest die
vorhandene magic-sammlung.json jetzt vor jedem Schreiben und
verweigert (mit erneuter Schreibsperre + erklärender Meldung):
leere lokale Sammlung über nicht-leerer Sicherung, savedAt
neuer als die letzte von diesem Handy geschriebene/geladene
Version, oder unlesbare Datei. Gilt auch für den manuellen
Sichern-Button. „Handy behalten“ überschreibt nur exakt die im
Dialog gezeigte Version (backupOverwriting mit savedAt-Abgleich);
geladene Versionen werden per noteLoaded als Basis vermerkt,
damit die nächste Sicherung sie nicht als fremd-neuer blockiert.
Sperr-/Basis-Prefs jetzt commit() statt apply() (überlebt
sofortigen Prozess-Tod). Hinweis Update von 1.5: Wurde zuletzt
in 1.5 nur geladen und seitdem nichts geändert, kann die erste
Änderung in 1.6 einmalig als „neuere Sicherung“ pausieren –
dann „Aus Drive laden“/erneut verbinden und entscheiden; es
geht nichts verloren. Verifiziert: Version 1.6/Code 7, gleiches
Paket, gleiche Debug-Signatur wie 1.5 (Zertifikat-SHA-256
6544c946…fa7e), nur Kamera+Internet, zipalign OK, Dex-Scan nur
7 fehlende Annotations-Klassen (+ libcore/io/Memory, Runtime).
Nicht auf echtem Gerät getestet.

## v1.7 (Preise deutscher Drucke ergänzen)
Deutsche Drucke haben bei Scryfall meist keinen EUR-Preis (eur=null),
der englische Druck derselben Edition (gleiches Set + Sammlernummer)
schon – die Web-App zeigte diese Preise, die Handy-App „– €“.
Neu: Fehlt der angezeigte Preis (normal: eur, Foil: eur_foil), holt
die App ihn asynchron im Hintergrund vom englischen Druck
(Scryfall /cards/{set}/{nummer}/en) und speichert ihn an der Karte.
Jedes Feld wird nur aus seinem Gegenstück gefüllt: Ein Foil-Preis
wird nie für eine normale Karte gezeigt – Yuna FIN 549 (eur auch
englisch null, nur eur_foil 138,91 €) bleibt ehrlich „– €“, bis sie
als Foil markiert wird. Beispiele (Scryfall, 19.12.2026):
Eingefroren CSP 35 → 0,08 €, Spider-Girl SPM 149 → 0,10 €,
Geschütztes Gestrüpp ECC 167 → 0,23 €.
Auslöser: Scannen/Hinzufügen (Store.add, Preis kommt nach, Scan-
Tempo unverändert, Banner aktualisiert sich), Laden der Sammlung
(bestehende Karten ohne Preis werden beim Anzeigen im Hintergrund
ergänzt, auch nach Drive-Laden), Detailansicht, Foil-Umschalten und
manuelle Suche (erste 12 Treffer ohne Preis). Ein „Preise
aktualisieren“-Button existiert nicht und wurde nicht hinzugefügt.
Rate-Limits: ein sequentieller Hintergrund-Thread, mindestens
110 ms zwischen Preis-Anfragen, Cache inkl. bekannter leerer
Ergebnisse (404/kein Preis wird nicht erneut gefragt), Fehlversuche
erst nach 60 s erneut, pro Sitzung jede Karte höchstens einmal
geprüft. Speichern läuft über den normalen save()-Weg, Drive-Sync
und alle Schutzregeln der 1.6 (vor Schreiben lesen, leere Sammlung
überschreibt nie, neueres savedAt sperrt) unverändert; Sammlung
sonst nicht verändert, kein neues JSON-Feld. Button-Layout der 1.6
unangetastet. Logik auf dem Desktop mit Fixture-Antworten in den
echten Scryfall-Preisen getestet (Sandbox-Java kommt nicht ins
Netz; die Beispielpreise selbst per curl bei Scryfall geprüft).
Verifiziert: Version 1.7/Code 8, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.6
(Zertifikat-SHA-256 6544c946…fa7e), nur Kamera+Internet
(+ interne AndroidX-Signatur-Permission), zipalign OK, Dex-Scan:
fehlende Klassen identisch zu 1.6 (nur Annotations- und
Android-Runtime-Klassen). Nicht auf echtem Gerät getestet.

## v1.8 (Titel scrollt weg, Filter sticky + Liquid Glass)
Jens (19.12.2026): Beim Scrollen durch die Karten soll der Titel
(Magic-Schriftzug + „Sammlung“) wegscrollen, Filter und Farben
bleiben oben stehen; das zuvor nur notierte Material-3-/Liquid-
Glass-Design (wie iPhone/HyperOS 4) doch jetzt schon mitmachen.
Umsetzung activity_main: CoordinatorLayout + AppBarLayout.
Titelblock (Logo, „Sammlung“, Kartenanzahl/Gesamtwert) mit
scroll|snap-Flags scrollt weg und kommt erst oben wieder; das
Glas-Panel darunter (Drei-Zustände-Farb-Filter W/U/B/R/G/C,
Hinweiszeile, Suchen/Sortieren/Export, Drive-Buttons + Status)
hat keine Scroll-Flags und bleibt oben fixiert und bedienbar.
Das Kartenraster liegt per appbar_scrolling_view_behavior unter
der AppBar (nie unter dem Panel, nichts wird verdeckt) und
behält 96 dp Abstand unten, damit der schwebende Scannen-Button
weder Filter (oben) noch letzte Karten verdeckt. Einen eigenen
Mehrfarbig-Filter gibt es in der Android-App nicht (nur die
sechs Farbkreise); die Farbkreise schrumpfen jetzt bei schmalen
Bildschirmen gleichmäßig mit (max. 52 dp, Formel in
buildFilterRow), damit Weiß/Farblos außen im Panel nicht
abgeschnitten werden. Alle sechs Buttons unverändert gleich
groß (56 dp, Gewicht 1, AutoSize 10–13 sp, maxLines 2, Texte
vollständig), Scannen-FAB minHeight 56 dp.

Liquid Glass, ehrliche Annäherung: Echter Backdrop-Blur
(verschwommener Inhalt hinter einer Fläche) ist für In-App-
Views auf Android nicht verfügbar – RenderEffect (API 31+)
verwischen nur die eigene Darstellung einer View, nicht das
dahinter; auf Panel/Buttons gelegt würde es die Schrift
verwischen. Deshalb: halbtransparente Verlaufsflächen mit
Lichtkante (glass_panel: Weiß-Verlauf 30 %→Gold-Hauch, 1-dp-
Lichtrand, Glanzlinie oben, 28-dp-Rundung) über tiefem
Magic-Verlauf (magic_background, Braunschwarz→Violettschwarz)
mit drei Farb-Glows (Gold/Blau/Violett, originale
Manasymbole und Magic-Schriftzug unverändert), die auf
API 31+ per RenderEffect.createBlurEffect(60) echt geblurrt
werden (MainActivity.applyGlassBlur, try/catch) und darunter
als weiche Radialverläufe auslaufen; minSdk bleibt 26.
Buttons als geräuchertes Glas (dunkler Tint, Lichtrand,
18-dp-Rundung, Gold-Ripple, cremefarbene Schrift), Farbkreise
als Glas-Scheiben (Zustandsfarben Gold/Rot unverändert),
Karten leicht durchscheinend (80 % Deckung, Gold-Lichtrand,
18-dp-Rundung), Scannen-FAB durchscheinendes Gold mit
Lichtrand, Scan-Buttons dunkles Glas über dem Kamerabild.
Kontraste nachgerechnet: Button-Schrift ~7,8:1, Hinweis-/
Statuszeile auf Panel ≥4,9:1, FAB-Schrift ~7,4:1, Karten-
schrift ~14,6:1. Sammlung, Drive-Sync (magic-sammlung.json,
alle Schutzregeln) und Preis-Nachladen der 1.7 unverändert;
keine Logik außer Filterkreis-Größe und Glow-Blur angefasst.
Verifiziert: Version 1.8/Code 9, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.7
(Zertifikat-SHA-256 6544c946…fa7e), nur Kamera+Internet
(+ interne AndroidX-Signatur-Permission), zipalign OK,
Dex-Scan: fehlende Klassen identisch zu 1.7 (nur Annotations-
Klassen + org.json aus der Android-Runtime), neue IDs/
Drawables und applyGlassBlur im Dex/den Ressourcen vorhanden.
APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-1.8.apk, 27.579.587 Bytes, SHA-256
019e715773ab4bcb0c8f769e5103b7292a5b9fcd78397a0ddc33a4887060c279.
Nicht auf echtem Gerät getestet (Scroll-/Snap-Verhalten und
Glas-Look auf Jens' Handy noch zu prüfen).

## v1.9 (Web-Design + Foil-Schimmer + Sortier-Auswahlfenster)
Jens (20.12.2026): Die Web-App sieht schöner aus, Design auf die
Handy-App übertragen, jetzt umsetzen – und doch alles in dieser
Runde, also auch mehr Sortierungen über ein Auswahlfenster.
Design jetzt 1:1 die dunklen Material-3-Tokens der Web-App
(theme.css): Surface #16130D, Container #1E1A12/#231E15/#2D281D/
#383127, Primary-Gold #F0C35C, On-Surface #EAE1D3, Variante
#CFC5B4, komplettes Farbschema im Theme (Dialoge/Sheets/Schalter
ziehen mit). Kopfzeile wie Web-Hero: „SAMMLUNG“ in Serifenschrift
gesperrt und gedämpft, Gesamtwert groß in Gold, darunter
„X Karten · Y verschiedene“. Hintergrund mit den vier Web-
Eckfarben (Gold/Blau/Grün/Rot) als geblurrte Glows (API 31+
RenderEffect wie 1.8). Glas-Panel, Titelbalken, Sheets und
Suchfeld als Web-Glasflächen (halbtransparent + Glanzverlauf +
Lichtkante weiß 20 %); ehrlich wie 1.8: kein echter Backdrop-Blur
in Android-Views, Füllungen bleiben dunkel genug (Kontraste
nachgerechnet, alle Texte ≥ 7,9:1, meist > 10:1). Buttons als
Web-Pills (Rundung 28 dp = halbe Höhe): Suchen tonal
(Secondary-Container), Sortieren/Export/Drive outlined mit
Goldschrift, alle sechs weiter gleich groß (56 dp, Gewicht 1,
AutoSize 10–13 sp, maxLines 2, Texte vollständig). Scannen-FAB
Rundung 16 dp wie Web, durchscheinendes Gold mit Lichtkante.
Farbkreise: Gold-/Fehler-Container-Farben der Web-Chips,
Drei-Zustände-Logik unverändert, Titel scrollt weiter weg,
Filter/Farben sticky.

Kartenkacheln wie Web: schwarzer Kartenrahmen (#05060A, 3 dp
Rand) mit farbgetöntem Ring in Kartenfarbe (mehrfarbig Gold,
farblos Grau), Anzahl-Badge schwarz/gelb, Foil-Badge „✨ Foil“,
darunter Glas-Namensschild mit Manakosten-Symbolen, dann
Seltenheits-Edelstein (Web-Verläufe) + Editionssymbol in
Seltenheitsfarbe (Web-Dark-Werte, inkl. Spezial/Bonus Violett),
Set · Nummer und Preis. Foil-Schimmer wie Web (.foil-shimmer):
animierter, schräg laufender Glanzstreifen (Weiß/Blau-Kern mit
zarten Regenbogen-Rändern, 45 % Breite, 2,6 s ease-in-out,
−18°) über dem Kartenbild in Raster, Detailansicht und
Suchergebnissen – nur bei Foil-Karten, Nicht-Foil unverändert,
Kartenlesbarkeit bleibt (Streifen halbtransparent).
Detailansicht wie Web: Glas-Sheet mit Ziehgriff, Rahmen-Karte
links (140 dp) mit Schimmer/Foil-Badge, rechts englischer Name,
Manakosten + Farb-Punkte, Typzeile im Glas-Titelbalken mit
Editionssymbol, Liste Edition/Seltenheit (mit Edelstein)/
Erschienen/Preis (Gold, „(Foil)“, Gesamtpreis), Kartentext in
Pergament-Textbox (Serifenschrift, Verlauf #F7EED6→#ECDFC0),
Anzahl/Foil/Löschen als Glas-Buttons (Löschen Fehler-Outlined).
Suchdialog mit Pillen-Suchfeld und gerahmten Trefferbildern,
Scan-Erfolgsbox dunkles Glas statt Goldfläche. Funktionen
(Detail, Export, Drive-Sync-Schutz, Preis-Nachladen, Scan-Tempo)
unverändert.

Sortierung: Antippen öffnet jetzt ein Auswahlfenster (Glas-
Bottom-Sheet mit Ziehgriff, „Aktuell: …“, 13 Optionen, aktuelle
mit Radio-Punkt, Häkchen und Secondary-Container-Highlight
markiert; Auswahl wird gespeichert und überlebt Neustarts) statt
bei jedem Tippen weiterzuwechseln. Optionen: Neueste/Älteste
zuerst, Name A–Z/Z–A (deutsche Sortierung), Preis auf-/absteigend
(Karten ohne Preis immer ans Ende, nie als 0 €; Foil-Karten mit
Foil-Preis), Seltenheit (mythisch → häufig), Erscheinungsdatum
neueste/älteste Edition zuerst, Edition/Set A–Z (dann
Sammlernummer numerisch), Farbe (W-U-B-R-G, mehrfarbig, farblos;
Farbidentität), Manakosten (niedrigste zuerst, X = 0, Hybrid
zählt), Anzahl (meiste zuerst); Gleichstände immer Name A–Z.
Erscheinungsdatum: neues Feld releasedAt (Scryfall released_at)
wird beim Scannen/Suchen direkt gespeichert; Bestandskarten ohne
Datum bekommen es asynchron im Hintergrund über denselben
Englisch-Druck-Request wie die fehlenden Preise (ein Request für
Preis + Datum, sequentiell, 110 ms Abstand, Cache, Cooldown –
Scan-Tempo unverändert, Drive-Sync-Schutzregeln unverändert;
das neue Feld steht auch in magic-sammlung.json und wird von der
Web-App ignoriert, bis sie es kennt – nach einem Web-Sync lädt die
APK es einfach erneut nach). Karten ohne Datum stehen bei beiden
Datums-Sortierungen am Ende, bis das Datum da ist.
Sortierlogik per Desktop-Test mit Fixture-Karten geprüft (alle
13 Ordnungen inkl. Preis-/Datums-Ende, Foil-Preis, JSON-
Roundtrip von releasedAt); released_at-Quelle live bei Scryfall
geprüft (FIN 549 en: 2025-06-13, CSP 35 en: 2006-07-21).
Gradle-Daemon scheiterte erneut („Could not receive a message
from the daemon“), daher manueller Offline-Build; Build-Skript
nimmt Version jetzt aus Konstanten und benennt die APK ohne Punkt
in der Version. Verifiziert: Version 1.9/Code 10, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.8
(Zertifikat-SHA-256 6544c946…fa7e), nur Kamera+Internet
(+ interne AndroidX-Signatur-Permission), zipalign OK, Dex-Scan:
fehlende Klassen identisch zu 1.8 (nur Annotations-Klassen +
libcore/io/Memory aus der Android-Runtime), Sorts/
FoilShimmerView/showSortPicker/releasedAt und alle neuen
Drawables/IDs im APK vorhanden. APK: your_files/
magic-kartensammlung-apk/Magic-Kartensammlung-v1-9.apk,
27.600.901 Bytes, SHA-256
57e74151e0f3ef449aa450bd7cdc70d7042dfacdf4bec8cd06c4039841f3c164.
Sammlung nicht angefasst. Nicht auf echtem Gerät getestet
(Glas-Look, Foil-Schimmer, Auswahlfenster und Scroll-Verhalten
auf Jens' Handy noch zu prüfen; Update über 1.8 erhält Daten/
Drive-Verbindung).

## v1.10 (Rot/Schwarz tauschen, bündig, Drive scrollt weg)
Jens (20.12.2026, drei zuvor notierte Wünsche, jetzt umsetzen):
1. Farb-Filter-Buttons: Rot und Schwarz getauscht, Reihenfolge jetzt
Weiß, Blau, Rot, Schwarz, Grün, Farblos (FILTER_COLORS/-NAMES in
MainActivity). Drei-Zustände-Verhalten und Filterlogik unverändert;
die Farb-Sortierung (W-U-B-R-G in Sorts) ist davon unberührt.
2. Bündige Ausrichtung der ganzen oberen Sektion auf zwei
Fluchtlinien: Außenkante 10 dp (Drive-Panel, Filter-Panel und
Kartenrahmen im Raster – Raster-Padding dafür 11→5 dp, plus 5 dp
Item-Margin), Innenkante 20 dp (10 dp Panel-Margin + 10 dp
Panel-Padding; Filterkreise, Hinweiszeile und alle Button-Reihen
beginnen/enden exakt dort, 6 dp Abstand zwischen Buttons und
zwischen Filterkreisen). Die Filterkreise hatten vorher je 4 dp
Außen-Margin und standen zentriert, also versetzt zu den Buttons;
jetzt keine Außen-Margins mehr, gewichtete Abstandshalter zwischen
den Kreisen schlucken die Restbreite, sodass erster/letzter Kreis
auf jeder Bildschirmbreite bündig mit den Button-Reihen darunter
abschließt (Kreise weiter gleich groß/quadratisch, max. 52 dp,
schrumpfen auf schmalen Handys). Titelblock-Padding 16→10 dp,
Leerzustand-Panel-Margin 24→10 dp, alles auf derselben Außenkante.
3. Drive-Bereich (Status + drei Buttons) aus dem fixierten
Glas-Panel heraus in den scrollenden Titelblock verlegt: eigenes
Glas-Panel (drivePanel, gleiche Außen-/Innenkante, Buttons
unverändert 56 dp/gleich groß/Texte vollständig) unter
Gesamtwert/Kartenanzahl im titleBlock (scroll|snap), scrollt also
mit dem Titel weg und kommt erst ganz oben wieder. Fixiert bleibt
nur das Filter-Panel (Farben, Hinweis, Suchen/Sortieren/Export).
IDs, Klick-Handler, Drive-Sync (magic-sammlung.json, alle
Schutzregeln), Preis-Nachladen, Scan, Export, Detailansicht,
Foil-Schimmer, Sortier-Auswahlfenster und Liquid-Glass-Design der
1.9 unverändert; keine Logik außer Filter-Reihenfolge und
Filterkreis-Abständen angefasst. Manueller Offline-Build wie
bisher (Gradle-Daemon weiterhin nicht benutzt). Verifiziert:
Version 1.10/Code 11, gleiches Paket de.jens.magiccollection,
gleiche Debug-Signatur wie 1.9 (Zertifikat-SHA-256 6544c946…fa7e),
nur Kamera+Internet (+ interne AndroidX-Signatur-Permission),
zipalign OK, Dex-Scan: fehlende Klassen identisch zu 1.9 (26, nur
Annotations- und Android-Runtime-Klassen), neue Reihenfolge
Rot vor Schwarz und drivePanel im Titelblock (scroll|snap,
Filter-Panel ohne Scroll-Flags) im APK nachgewiesen (dexdump/
aapt2 xmltree). APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-10.apk, 27.604.997 Bytes, SHA-256
e6d3cab3496aef04a4c78d56e0ade58d4303e3103f0fcf9e19262bc61388237d.
Sammlung nicht angefasst. Nicht auf echtem Gerät getestet
(Scroll-Verhalten mit Drive im Titel, bündige Kanten und neue
Farb-Reihenfolge auf Jens' Handy noch zu prüfen; Update über 1.9
erhält Daten/Drive-Verbindung).

## v1.11 (Startanimation)
Jens (20.12.2026): freigegebene Startanimation (Vorschau
startanimation-vorschau.html) in die Handy-App einbauen, jetzt
umsetzen. Beim Kaltstart der MainActivity liegt 1,5 s ein
Splash-Overlay über der parallel ladenden Sammlung (dunkler
Grund #100D09 mit dezentem Gold-Glow, passend zum Liquid-Glass-
Design, kein Ton, Touches blockiert, Elevation über FAB/Karten).
Nur der offizielle MTG-Schriftzug (vorhandenes
drawable-nodpi/magic_logo.png, kein Kreis/Münze), groß dargestellt
(85 % Bildschirmbreite, max. 340 dp; auf 360-dp-Handy ca. 306 dp),
Mitte bei 44 % Bildschirmhöhe. Ablauf exakt wie die Vorschau
(SplashView, eigenes Zeichnen, Uhr startet beim ersten Frame):
Start scale 0,05/transparent, sehr schnell groß
(cubic-bezier(.12,.9,.18,1) je Keyframe-Segment, bei 75 ms schon
~58 %, bei 250 ms ~93 %), bei 55 % (825 ms) minimales scale 1,04,
dann weich zur Ruhe auf 1,0, kein Bounce/Hakeln, Alpha ab 150 ms
voll. Ein heller diagonaler Schimmerstreifen (115°,
rgba(255,250,230,.45), ~15 % Logobreite) läuft einmal darüber:
0,8 s ab 0,35 s, cubic-bezier(.4,0,.2,1), auf die Logofläche
geclippt wie overflow:hidden in der Vorschau. Overlay blendet
über die letzten 220 ms aus und wird bei 1,5 s entfernt, Sammlung
dann bedienbar. Nur Kaltstart: Overlay wird nur bei
savedInstanceState == null in onCreate angelegt; Rückkehr aus
Scanner/Detail (gleiche Activity) und Neuerstellung
(Rotation/Prozess-Restore) zeigen sie nicht erneut. Fehler beim
Anlegen/Zeichnen entfernen das Overlay sofort, die App startet
immer. Sonst nichts angefasst: Liquid-Glass-Design,
Farb-Reihenfolge Weiß/Blau/Rot/Schwarz/Grün/Farblos, bündige
obere Sektion, Titel+Drive scrollen weg, Filter/Farben/
Sortierung fixiert, Foil-Schimmer, Sortier-Auswahlfenster,
Button-Texte, Drive-Sync-Schutzregeln, Preis-Nachladen,
Scan-Tempo/Genauigkeit, Export und Detailansicht unverändert
(einzige Layout-Änderung: id/rootLayout am Wurzelelement).
Animationskurve auf dem Desktop nachgerechnet (Skala/Alpha/
Schimmerposition je Zeitpunkt) und Komposition als Mock-Frames
gerendert/geprüft. Manueller Offline-Build wie bisher.
Verifiziert: Version 1.11/Code 12, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.10
(Zertifikat-SHA-256 6544c946…fa7e, Update über 1.10 erhält
Daten/Drive-Verbindung), nur Kamera+Internet (+ interne
AndroidX-Signatur-Permission), zipalign OK, Dex-Scan: fehlende
Klassen identisch zu 1.10 (25, nur Annotations- und Android-
Runtime-Klassen), SplashView/showSplash/splash_background/
magic_logo im APK vorhanden. APK: your_files/
magic-kartensammlung-apk/Magic-Kartensammlung-v1-11.apk,
27.605.077 Bytes, SHA-256
35b070d84d037a9b30bf49e78a5703a65cb6bf2f9f56a13d20852d5c862ae8a1.
Sammlung nicht angefasst. Nicht auf echtem Gerät getestet
(Startanimation auf Jens' Handy noch zu prüfen).

## v1.12 (Schimmer nur auf dem Schriftzug + 2 Sekunden)
Jens (20.12.2026): Der Schimmer der Startanimation darf nur über
den Schriftzug laufen, nicht über den Hintergrund; Animation auf
2 Sekunden verlängern. Ursache in 1.11: Der Schimmerstreifen wurde
nur auf das Logo-Rechteck geclippt (clipRect) – die transparenten
Teile des Logo-PNGs (46 % der Fläche) hellten mit auf. Neu in
SplashView: Logo und Schimmer werden in eine Offscreen-Ebene
(saveLayer auf die Logofläche) gezeichnet, der Schimmer-Gradient
mit PorterDuff.Mode.SRC_ATOP darübergelegt – Alpha-Maske der
Buchstabenform: Schimmer erscheint nur, wo das Logo Alpha hat,
proportional dazu; Hintergrund bleibt dunkel, Logo außerhalb des
Streifens unverändert (SRC_IN allein würde das Logo außerhalb des
Streifens löschen, deshalb SRC_ATOP). Auf dem Desktop mit dem
echten Logo nachgerechnet (premultiplizierte SRC_ATOP-Mathematik):
max. Alpha auf transparenten Pixeln im Streifen 0,00 (1.11: 0,45),
Logo-Pixel außerhalb des Streifens unverändert, im Kern im Mittel
+0,24 aufgehellt. Dauer 1,5 s → 2,0 s, alle Proportionen der
freigegebenen Animation behalten (gleiche Easings, Start scale
0,05, bei 100 ms ~58 %, bei 333 ms ~93 %, minimales 1,04 bei 55 %
= 1.100 ms, weich zur Ruhe, kein Bounce; Schimmerfenster
proportional 0,35/0,8 s → 467 ms Start, 1.067 ms Dauer, Ende
1.534 ms; Ausblenden weiter über die letzten 220 ms, Overlay bei
2,0 s entfernt, Sammlung dann bedienbar). Nur Kaltstart wie 1.11
(savedInstanceState == null; Rückkehr aus Scanner/Detail und
Neuerstellung zeigen sie nicht), Sammlung lädt parallel darunter,
dunkler Grund mit dezentem Gold-Glow unverändert; Fehler beim
Zeichnen (onDraw jetzt try/catch) entfernen das Overlay sofort.
Sonst nichts angefasst: Liquid Glass, Farb-Reihenfolge
Weiß/Blau/Rot/Schwarz/Grün/Farblos, Bündigkeit, Titel+Drive
scrollen weg, Filter/Sortierung fixiert, Foil-Schimmer,
Sortier-Auswahlfenster, Buttons, Drive-Sync-Schutz,
Preis-Nachladen, Scan, Export, Detail unverändert (nur Kommentare
in MainActivity auf 2,0 s angepasst). Gradle-Daemon erneut geprüft
(„Could not receive a message from the daemon“), daher manueller
Offline-Build wie bisher. Verifiziert: Version 1.12/Code 13,
gleiches Paket de.jens.magiccollection, gleiche Debug-Signatur
wie 1.11 (Zertifikat-SHA-256 6544c946…fa7e, Update über 1.11
erhält Daten/Drive-Verbindung), nur Kamera+Internet (+ interne
AndroidX-Signatur-Permission), zipalign OK, Dex-Scan: fehlende
Klassen identisch zu 1.11 (25, nur Annotations- und Android-
Runtime-Klassen), SRC_ATOP/saveLayer und Timing-Konstanten
2000/1780/467/1534 im Dex nachgewiesen, kein clipRect mehr im
Splash. APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-12.apk, 27.605.077 Bytes, SHA-256
5979f6069ca4ca2d1fd1c68de489045cc982734903bbbc5c84ebc2d8ba0d3697.
Sammlung nicht angefasst. Nicht auf echtem Gerät getestet
(maskierter Schimmer und 2-s-Ablauf auf Jens' Handy noch zu
prüfen).

## v1.13 (Scan: nächste Karte direkt + Genauigkeit + Bildabgleich)
Jens' Testbericht (20.12.2026): Nach dem Scannen wurde die nächste
Karte nicht direkt gescannt, wenn er sie reinhält; der Scan war noch
nicht genau genug. Dazu seine Idee: „für den Scanvorgang eine KI
schreiben" und „zum Lernen der KI einfach die Scryfall-Bilder nehmen".

Ursachen in 1.12: (1) Wiederbewaffnung verlangte 400 ms leeren Rahmen
(Anwesenheits-Check auf dunklem Kartenrand) – beim direkten Wechsel
ohne leeren Rahmen blieb die alte Karte „gehalten" und blockierte;
weiße/helle/full-art Karten fielen durch den Dunkelrand-Check und
wurden gar nicht erst per OCR gelesen. (2) Fehlgeschlagene Lesungen
wurden 1,5 s blockiert, eine konstant falsch gelesene Karte kam nie
durch. (3) Analyse nur 720p: Set-/Sammlernummer-Zeile ~14 px hoch,
entsprechend oft falsch gelesen. (4) Künstlernamen in der unteren
Zeile konnten als Set-Code gelesen werden (ganze Zeile wurde in
Großbuchstaben verwandelt). (5) Namens-Treffer ohne Edition fügte die
neueste Edition hinzu, auch wenn eine andere in der Hand lag;
Ähnlichkeitsschwelle 0,72 mit Präfix-Regel war zu locker. (6) Mehrere
Lookups liefen ungeordnet parallel, ein veraltetes Ergebnis konnte
nach dem Wechsel noch hinzufügen.

Neu (ScanLogic.java, reine Logik ohne Android-Abhängigkeiten, auf dem
Desktop simuliert; ScanActivity nur noch Kamera/OCR/Netzwerk):
Kamera startet einmal, OCR läuft immer automatisch (Anwesenheit ist
nur noch Re-Arm-Hinweis, kein OCR-Gate), Analyse in 1080p, Ausschnitt
mit 5 % Rand. Mehrstufige Auswertung: ML Kit OCR (trainiertes
ML-Modell auf dem Gerät) liest Name + Set/Nummer inkl. Konfidenzwerten;
dieselbe Lesung muss in mehreren Frames übereinstimmen (mit Edition
2, nur Name 3), bewegungsunscharfe Frames (Schärfe = Laplace-Varianz
der Y-Ebene) bestätigen nicht. Verifikation gegen Scryfall: Name und
Edition müssen zusammenpassen; Fuzzy-Name ohne Editions-/Nummern-
Bestätigung wird nie hinzugefügt, sondern automatisch weiter versucht
(Retry nach 700 ms statt 1,5-s-Blockade). Korrektur bei Widerspruch:
Kandidaten müssen Sammlernummer (Name-Ähnlichkeit ≥ 0,90) oder Set
(≥ 0,97) bestätigen und werden per eigenem Scoring gerankt
(Name 55 %, Edition 30 %, OCR-Konfidenz, Konsens-Frames); Gleichstand
= weiter versuchen statt raten. Direkter Wechsel ohne leeren Rahmen
startet sofort eine neue Erkennung, veraltete Lookup-Ergebnisse werden
per Generationszähler verworfen; dieselbe Karte erneut nach kurzem
Rausnehmen (≥ 250 ms leerer Rahmen / 300 ms nicht gesehen) wird wieder
hinzugefügt, gehaltene Karte erzeugt kein Duplikat. Deutsche Namen:
gedruckter Name + englischer Name werden verglichen, Umlaute/ß
normalisiert, Mana-Kosten-Reste am Namensende entfernt, Set-Code nur
aus gedruckten Großbuchstaben oder neben Sprachcode/Bullet,
Ziffern-Verwechslungen (O→0, I/L→1) in der Nummer korrigiert.

Jens' Scryfall-Bilder-Idee: teilweise ja, umgesetzt als Bildabgleich
statt Training. Von der gehaltenen Karte wird ein Artwork-Fingerabdruck
(64-bit dHash, flächengemittelt) berechnet und mit den Scryfall-
Referenzbildern der Kandidaten verglichen (nur Downloads, kein
Kamerabild verlässt das Handy, keine neuen Dritten, keine Kosten).
Er entscheidet bei mehrdeutigen Korrektur-Kandidaten und wählt bei
exaktem Namen ohne gelesene Edition die Edition, deren Artwork zur
gehaltenen Karte passt; bei Unklarheit wird nicht geraten. Hashes
werden dauerhaft gecacht (8 Byte pro Edition), Referenzbilder also
nur einmal pro Edition geladen (Scryfall-Rate-Limits: Kandidaten-
Suche und Hashes gecacht, Bildabgleich nur bei Mehrdeutigkeit).
Ein eigens trainiertes Modell wurde nicht gebaut: Es bräuchte
~100.000+ Scryfall-Drucke als Klassen bzw. ein Embedding-Modell mit
GPU-Training, Kamera-Augmentierung (Perspektive, Spiegelung, Hüllen),
einen Embedding-Index aller Drucke (zig MB) plus TFLite-Laufzeit in
der APK und würde bei jedem neuen Set veralten; OCR + Edition
identifiziert die Karte bereits eindeutig, wenn die untere Zeile
lesbar ist, und der Hash-Abgleich nutzt die Scryfall-Bilder direkt
und bleibt automatisch aktuell. Das ist die ehrliche, sofort nutzbare
Variante seiner Idee; ein trainiertes Embedding-Modell wäre ein
eigenes größeres Projekt mit unbewiesener Genauigkeit.

Tests: Scan-Sequenz auf dem Desktop mit dem echten ScanLogic-Code
simuliert (19/19): Karte rein → hinzugefügt (simuliert 250 ms bei
120-ms-Frames + 250-ms-Lookup), direkter Wechsel ohne leeren Rahmen,
dieselbe Karte erneut nach Rausnehmen, gleiche Karte andere Edition
direkt danach, unklarer Frame → automatischer Retry, Name/Edition-
Widerspruch und Fuzzy-Name-ohne-Edition fügen nie hinzu, Set- bzw.
Nummer-Verleser werden über Name+Nummer bzw. Name+Set korrigiert,
unscharfer Frame bestätigt nicht, veraltetes Ergebnis nach Wechsel
wird ignoriert, Extraktion inkl. Künstlername/kleingeschriebenem Set.
Echte Scryfall-Antworten geprüft (SPM 180 de, Kandidaten-Suche,
Zeiten ~0,7–1,1 s aus der Sandbox) und Artwork-Hash an echten
Bildern: SPM 180 vs. 206 Abstand 34, dieselbe Karte verschoben/
aufgehellt Abstand 7–14 (flächengemittelt; Einzelpixel war mit 19–28
zu empfindlich und wurde verworfen). Sammlung nicht angefasst
(keine Testkarten hinzugefügt). Nicht auf echtem Gerät getestet:
echte Kamera, ML-Kit-OCR-Qualität, Tempo bis zum Ton und
Artwork-Abgleich unter Spiegelung/Hülle kann nur Jens auf dem Handy
bestätigen (POCO X7 Pro). Sonst nichts angefasst: Startanimation
2 s Schimmer nur Schriftzug, Liquid Glass, Farb-Reihenfolge
Weiß/Blau/Rot/Schwarz/Grün/Farblos, Bündigkeit, Scroll-Verhalten,
Foil-Schimmer, Sortierfenster, Buttons, Drive-Sync-Schutz,
Preis-Nachladen, Export, Detail unverändert (nur ScanActivity,
neues ScanLogic, Scryfall-Kandidatensuche + Versionsnummern).
Verifiziert: Version 1.13/Code 14, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.12
(Zertifikat-SHA-256 6544c946…fa7e, Update über 1.12 erhält
Daten/Drive-Verbindung), nur Kamera+Internet (+ interne
AndroidX-Signatur-Permission), zipalign OK, Dex-Scan: fehlende
Klassen identisch zu 1.12 (10 Annotations-Klassen + Android-Runtime),
ScanLogic im Dex vorhanden. APK: your_files/
magic-kartensammlung-apk/Magic-Kartensammlung-v1-13.apk,
27.613.269 Bytes, SHA-256
3b30e15cec8f939f2bff39e998729386df73a681caa70d3c18162551638a07e1.

Version 1.14 (20.12.2026) – Scan-Reparatur nach Jens' Gerätetest
(„langsam und gar nicht“ bei 1.13): Konsens-Zwang entfernt (1 Frame +
Scryfall-Verifikation ist das Tor: Name+Edition bzw. exakter Name),
Artwork-Hash-Downloads blockieren das Hinzufügen nicht mehr (kein
Kandidaten-/Referenzbild-Laden vor dem Add), Analyse zurück auf
bewährte 720p (1080p-OCR zu langsam), Namens-Jitter setzt die Karte
nicht mehr zurück (Ähnlichkeit 0,72 statt 0,85), Retry 300 ms.
Simulation mit OCR-Jitter: 1.13-Modell 0/10, 1.14 10/10, Ø 780 ms
(180 ms Frame + 600 ms Lookup angenommen). Nicht auf echtem Gerät
getestet. APK: Magic-Kartensammlung-v1-14.apk, 27.613.269 Bytes,
SHA-256 79a36937175e105ffd162795e9c6a079f99cb524fda9499b1c4728d2ca6baf8e.

## v1.15 (Scan hängt bei „ruhig halten“ auf dem Tisch)
Jens' Gerätetest (20.12.2026 22:36): Karte liegt auf dem Tisch, Handy
liegt fest aufgelegt, nichts bewegt sich – App sagte dauernd „ruhig
halten“ und scannte nicht. Ursache im Code: Es gab gar kein
Bewegungs-Gate; „ruhig halten“ war die Meldung, wenn die
Scryfall-Verifikation eine Lesung nicht bestätigte. Auf dem Tisch
liest OCR aber jeden Frame gleich falsch (winzige Set-/Nummern-Zeile
bei 720p): War Set oder Nummer verlesen, scheiterte die Verifikation
identisch in jedem Frame, die Namens-Exakt-Prüfung wurde bei
gelesener Edition nie versucht, mergeInto ersetzte eine falsche
Edition nie – Endlosschleife mit irreführender Meldung. Dazu setzte
jede alternierende Editions-Lesung (AF-Pumpen kippt eine Ziffer) die
Episode zurück, entwertete den laufenden Lookup und reihte Lookups
unbegrenzt in die Warteschlange; Ergebnisse kamen nur noch veraltet an.

Neu (ScanLogic.Scanner + ScanActivity.lookup): Episode sammelt bis
zu 16 Lesungen; alternierende Editions-Lesungen sind dieselbe Karte
(Name entscheidet), nicht jedes Mal eine neue. Lookups laufen
single-flight (neueste Lesung gewinnt, keine Warteschlange).
Spätestens nach ~1 s ohne Hinzufügen läuft ein erzwungener
Best-of-Versuch: Mehrheitswahl je Feld (Name/Set/Nummer getrennt),
jede gelesene Edition wird parallel geprüft, Korrektur-Treffer
müssen eine in irgendeinem Frame gelesene Nummer (Name ≥ 0,90) oder
ein gelesenes Set (Name ≥ 0,97) bestätigen, danach Artwork-Hash und
– nur bei inkonsistenten Editions-Lesungen oder manuellem Tippen –
Exakt-Name. Eine konsistent gelesene Edition, die eine andere Karte
ist, wird nie geraten; dann sagt die App konkret, was gelesen wurde
und warum es nicht passt, und „Jetzt erkennen“ nimmt den
Namens-Treffer. „Ruhig halten“ gibt es nicht mehr; Bewegung/Schärfe/
Anwesenheit sind keine Gates (Schärfe zählt nur noch für die
Artwork-Referenz). Neue Diagnose-Zeile im Scanner (dezent, 11 sp):
Rahmen ja/nein, Bewegung % (Median-korrigiert, Belichtung/AF zählt
nicht als Bewegung), Schärfe, aktuelle Lesung, Versuche, Grund.
Web-App erzwingt das Foto schon seit jeher nach 1 s; Diagnose-Zeile
dort noch nicht nachgezogen (Artifact-Edit nötig).

Simulation mit echtem ScanLogic-Code (tools/ScanSim.java, 150-ms-
Frames, 600 ms Lookup angenommen): 12/12 – Tisch Nummer verlesen
750 ms, Tisch Set+Nummer falsch + Best-of/Artwork 1.350 ms,
AF-Pumpen alternierend 750 ms, Hand-Zittern/Namens-Jitter 750 ms,
Name leicht verlesen + Nummer, direkter Wechsel, kein Duplikat,
gleicher Name andere Edition, Schutzfälle fügen nichts Falsches
hinzu, Bewegungs-Metrik Rauschen/Belichtung 0 % vs. echte Bewegung
74 %. Die Simulation fand und fixte zwei eigene Bugs
(Korrektur-Ergebnis als Wechsel verworfen, Duplikat nach
Re-Arm bei verlesener gehaltener Karte). Sammlung nicht angefasst,
keine Testkarten. Nicht auf echtem Gerät getestet: Jens' Tisch-Test
entscheidet (Kamera auf dem Hintergrund-Bildschirm sieht die echte
Karte nicht). Verifiziert: Version 1.15/Code 16, gleiches Paket
de.jens.magiccollection, gleiche Debug-Signatur wie 1.14
(Zertifikat-SHA-256 6544c946…fa7e, Update über 1.14 erhält Daten/
Drive), nur Kamera+Internet (+ interne AndroidX-Signatur-
Permission), zipalign OK, Dex-Scan: fehlende Klassen identisch zu
1.14 (nur Annotations- und Android-Runtime-Klassen), diagnoseText
in den Ressourcen. APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-15.apk, 27.621.461 Bytes, SHA-256
3392d23f5df2281b33fcafe76b462af68a5097b71299981eebb935394cf19ce6.

## v1.16 (Scan: kein Dreifach-Add, keine falschen Karten)
Jens' Gerätetest (20.12.2026 22:49): „Der hat jetzt die erste Karte
direkt instant dreimal reingetan und danach zwei Karten falsch
gemacht“. Die falschen/doppelten Karten hat Jens selbst gelöscht.

Ursachen in 1.15: (1) Keine echte Sperre – nur lastAdded plus
Sichtungs-Zeitstempel. Re-Arm nach 1,5 s ohne Namens-Sichtung ≥0,97
auch bei Karte im Rahmen (OCR-Jitter + verlesene Edition = keine
Sichtung), ebenso 250 ms Anwesenheits-Flackern + 300 ms ungesehen.
Eine verlesene Edition, die auf eine andere echte Edition zeigte,
startete eine neue Episode; deren Add machte die Original-Lesung
wieder „anders“ (Flip-Flop A-B-A). Ein einzelner Alias-Key mit 4 s
Ablauf hielt alternierende Verleser nicht. (2) Falsche Karten:
Editions-Treffer schon ab Namens-Ähnlichkeit 0,75 (ohne Namen sogar
immer), Best-of-Mehrheit je Feld kombinierte Name/Set/Nummer aus
verschiedenen Frames zu einer nie so gelesenen Karte, Korrektur
akzeptierte eine in irgendeinem Frame gelesene Nummer ab Ähnlichkeit
0,90 und nahm den besten Score ohne Eindeutigkeits-Abstand,
Exact-Name-Einzeltreffer und Artwork (Abstand ≤18, Margin ≥6) fügten
auch gegen konsistent gelesene Edition hinzu, „Jetzt erkennen“
umging die Duplikat-Sperre.

Neu (ScanLogic.decide + Scanner-Sperre, ScanActivity.lookup):
Pro Episode genau ein Add – Episoden-ID ist Einmal-Token (Scanner
verbraucht es, ScanActivity prüft es vor Store.add erneut), Lookups
single-flight über alle Pfade (normal/Best-of/Retry/Korrektur/Hash/
manuell). Nach dem Add Sperre auf diese Edition: passende, alias-
bekannte oder nur mehrdeutige Lesungen (ähnlicher Name, Edition in
Edit-Distanz 1) starten keine Episode; Mehrdeutiges muss 4 Frames/
450 ms identisch wiederkehren, bevor es als Wechsel geprüft wird,
und ein Ergebnis, das die gesperrte Karte ist (oder eine schwach
belegte nahe Edition desselben Namens), wird unterdrückt. Sperre
öffnet nur bei nachgewiesener Abwesenheit (Rahmen leer UND keine
Lesung, beides ≥700 ms) oder sicher bestätigter anderer Karte.
Auto-Add nur bei eindeutiger, wiederholter Evidenz aus den
Episoden-Lesungen (frischer Snapshot zur Entscheidungszeit):
Edition+Name zusammen ≥2 Frames, oder Korrektur genau eines Felds
(Name exakt ≥3, anderes Feld konsistent, Verleser in Edit-Distanz 1),
oder Artwork Abstand ≤12 mit Margin ≥10 plus passendem Set/Nummer-
Fakt, oder bewiesen einzige Edition eines exakten Namens
(Scryfall.exactNameTotal, gecacht). Nur ein Qualifikant darf
hinzufügen; sonst weiter versuchen oder Auswahl anzeigen (exakte-
Name-Editionen antippen, ab ~2,5 s oder sofort bei „Jetzt erkennen“,
an die Episode gebunden, veraltet/gesperrt wird abgelehnt). Manuell
umgeht weder Sperre noch Gate. Tisch-Aufbau bleibt: Best-of-Versuch
spätestens ~1 s, aber ohne Raten; direkter Wechsel und gleicher
Name/andere Edition gehen weiter direkt. Diagnose-Zeile um
Sperrstatus und Add-Grund ergänzt. Modal-Lesung (häufigste komplette
Lesung) ersetzt die Feld-Mehrheit.

Simulation mit echtem ScanLogic-Code (tools/ScanSim.java, 150-ms-
Frames, 600 ms Lookup, decide() wie in der App): 21/21, Adds
gesamt 20, falsche/Duplikat-Adds 0 – Tisch exakt+Flackern genau
1 Add bei 750 ms, Nummer verlesen Korrektur 750 ms, Set+Nummer
falsch + Artwork klar 1.350 ms, Artwork schwach 0 Adds + Auswahl,
Flip-Flop/gehalten verlesen/Force-Spam/Parallel-Spam je genau
1 Add, kein Re-Arm bei OCR-Loch, Re-Arm nach 900 ms Wegnehmen,
Wechsel A→B und gleicher Name/andere Edition je 2 Adds (B bei
+750 ms nach Wechsel), ähnliche Karte Wechsel, Fuzzy+Nummer-
Kollision 0, Best-of-Falle 0 + Auswahl, Name/Edition-Widerspruch
0 + Auswahl, konsistente Edition schlägt Artwork, Name-only
mehrdeutig Auswahl+Tap, Name-only einzige Edition Add,
Edition-only Auswahl+Tap, Wechsel während Lookup nur B,
veraltete Auswahl blockiert. Sammlung nicht angefasst. Nicht auf
echtem Gerät getestet: Jens' Tisch-/Wechsel-Test entscheidet
(echte OCR-Qualität, Auswahl-UI, Anwesenheits-Erkennung auf seinem
Tisch). Web-App in dieser Runde nicht nachgezogen (Sperre/Auswahl
dort noch offen). Sonst nichts angefasst: Startanimation 2 s,
Liquid Glass, Farb-Reihenfolge, Scroll, Foil, Sortierfenster,
Drive-Sync-Schutz, Preis-Nachladen, Export, Detail unverändert
(MainActivity/SplashView/Store nicht berührt). Manueller
Offline-Build wie bisher. Verifiziert: Version 1.16/Code 17,
gleiches Paket de.jens.magiccollection, gleiche Debug-Signatur wie
1.15 (Zertifikat-SHA-256 6544c946…fa7e, Update über 1.15 erhält
Daten/Drive), nur Kamera+Internet (+ interne AndroidX-Signatur-
Permission), zipalign OK, Dex-Scan: fehlende Klassen identisch zu
1.15 (nur Annotations- und Android-Runtime-Klassen, keine neuen),
selectionBox/selectionButtons in den Ressourcen. APK:
your_files/magic-kartensammlung-apk/Magic-Kartensammlung-v1-16.apk,
27.629.653 Bytes, SHA-256
ea8fa0e8e7eb0deb2929d83af72e7c41a6220f6a16638f3a76ab881d176d8302.

## v1.17 (Gleiche Karte nie zweimal hintereinander + erkannte Karte wird eingeloggt)
Jens' Gerätetest 1.16 (20.12.2026 23:45): „Ich sehe das er die richte
Karte erkannt hat, aber sie wird nicht eingeloggt. Und es passiert
immernoch mit dem 2x die gleiche hintereinander. Sperr das zwei gleiche
hintereinander eingescannt werden können.“

Ursache Doppel-Add: Die 1.16-Sperre öffnete sich nach bewiesener
Abwesenheit (Rahmen leer UND keine Lesung, beides ≥700 ms) – Karte
rausnehmen und dieselbe wieder reinhalten addete sie erneut, und auf
dem Tisch reichten Anwesenheits-Flackern + 700-ms-OCR-Loch, ohne dass
sich die Karte bewegt hätte. Das war der Pfad fürs zweite gleiche Add.
Ursachen „erkannt, aber nicht eingeloggt“ (alle mit echtem 1.16-Code
nachgestellt): Korrektur-Stufen verlangten collectorFrames==0/
setFrames==0 – wurde die richtige Nummer einmal gelesen und sonst
dominant verlesen, fiel die Karte zwischen alle Stufen (und ein
Nachbar-Druck konnte stattdessen falsch gewinnen); naher Name
(1 Buchstabe daneben) + verlesene, nicht existierende Edition ergab
gar keine Auswahl (nur Exakt-Name-Drucke wurden angeboten);
Auswahl wurde genau einmal pro Episode gezeigt, nach Verwerfen brachte
„Jetzt erkennen“ auf einem OCR-Null-Frame sie nie zurück, und ein Tap
nach Episoden-Ablauf (OCR-Loch beim Editionen-Lesen) wurde als
„veraltet“ abgelehnt; ähnliche Karte mit ferner Edition und
alternierenden Namens-Varianten hing im Streak-Gate der Sperre;
nahe Edition gleichen Namens wurde bei <3 Beleg-Frames verworfen statt
erneut geprüft (Schleife bei schnellem Cache-Lookup + langsamen
Frames); swappedDuringLookup wertete eine verlesene Edition bei
exaktem Namen als Kartenwechsel. Dazu: bis zu 8 Auswahl-Buttons ohne
Scroll drückten die Box vom Bildschirm, und ein hängender
Lookup/OCR-Aufruf hätte den Scanner für die Sitzung blockiert.

Harte Regel (Jens): Dieselbe Karte (Name + Set + Sammlernummer) kann
nie zweimal hintereinander gescannt werden. Foil unterscheidet nicht –
der Scanner kann Foil nicht sehen; eine Foil-Kopie wird manuell über
Suche/Detail hinzugefügt. Die zuletzt gescannte Karte bleibt gesperrt
über Wegnehmen, Scanner-Neustart und App-Neustart (SharedPreferences
„scan_block“, commit(), beim Scanner-Start geseedet), bis eine andere
Karte gescannt wird (ersetzt die Sperre) oder eine Karte manuell
außerhalb des Scanners hinzugefügt wird (Suche-Tap oder Detail-„+“
löscht die Sperre; Löschen/Minus/Foil-Umschalten löst sie nicht).
Alle Scanner-Add-Pfade (normal/Best-of/Retry/Korrektur/Hash/manuell
im Scanner/Auswahl-Tap) laufen durch dieselbe zentrale Sperre in
Scanner.add() vor dem Token-Verbrauch; gleiche Lesungen starten gar
keine Episode, die gesperrte Karte wird aus jeder Auswahl gefiltert,
Anzeige „Gleiche Karte wie zuletzt – gesperrt: …“, kein Ton, keine
Mengenänderung. Sprachvarianten derselben Edition zählen als gleiche
Karte. Einmalig nach dem Update: 1.16 hat die letzte Karte nicht
gespeichert, die allererste Karte in 1.17 könnte also noch die letzte
aus 1.16 wiederholen – ab dem ersten 1.17-Scan gilt die Sperre
lückenlos. Diagnose-Zeile zeigt Lesung, Gate-Grund und Sperrstatus
inkl. „gleiche wie zuletzt“.

Eingeloggt statt Stall, ohne falsche Karten: ein klarer Frame (Name +
Edition exakt zusammen) + Name exakt ≥3× + Set ≥2× und kein anderer
Druck passt zu einer gelesenen Edition exakt und keine dominante
Lesung widerspricht → Add mit weniger Frames; Korrektur erlaubt jetzt
auch gelegentlich richtig gelesene Felder (passt ein Nachbar-Druck
genauso, gibt es Auswahl statt Raten); Name exakt für Korrektur/
Einzel-Edition ≥2 statt ≥3; Auswahl bietet auch Nah-Name-Drucke,
erscheint nach 1,8 s (manuell sofort), kommt nach Verwerfen +
„Jetzt erkennen“ zurück, bleibt bei OCR-Löchern antippbar, Tap zählt
auch nach Episoden-Ablauf (veraltet nur bei neuer Episode/Add/
Verwerfen), max. 6 Editionen in scrollbarer Box (300 dp), keine
Neuzeichnung unter dem Finger. Nahe Edition/Konflikt behält die
Episode und prüft mit mehr Frames erneut; verifizierte Karte wird
auch nach langem Lookup eingeloggt; Lookup-Fehler beantwortet den
Scanner immer, Watchdogs für hängenden Lookup (12 s) und OCR (4 s);
Store-Fehler verbrennt kein Token und stellt die vorige Sperre wieder
her. Ähnlicher Name mit ferner Edition ist ein Wechsel, mehrdeutige
Lesungen dürfen nach 1,2 s Persistenz geprüft werden statt nur nach
identischem Streak.

Simulation mit echtem ScanLogic-Code (tools/ScanSim.java, 150-ms-
Frames, 600 ms Lookup, decide() wie in der App): 35/35, Adds gesamt
33, falsche/Duplikat-Adds 0 – Tisch exakt 1 Add bei 750 ms (Ton-Zeit
= Add-Zeit, Ton läuft sofort in der App), gemischte Korrektur und
ein-klarer-Frame je 1 Add bei 750 ms, Set+Nummer falsch + Artwork
1.350 ms, dieselbe Karte nach Wegnehmen/Spam/Force gesperrt mit
Anzeige (genau 1 Add), andere Karte geht, erste danach wieder,
Persistenz-Seed und manueller Release, schwache Lesung Auswahl statt
Stillstand + Tap, Auswahl verworfen/manuell und Tap nach Ablauf,
ähnlicher Name ferne Edition Wechsel, nahe Edition Episode bleibt,
Korrektur mehrdeutig Auswahl, Sprachvariante gesperrt,
Parallel-/Retry-/Force-Spam genau 1 Add, alle 1.16-Schutzfälle
(Flip-Flop, Best-of-Falle, Widerspruch, Artwork schwach, veraltete
Auswahl) weiter ohne falsche Adds. Sammlung nicht angefasst, keine
Testkarten. Nicht auf echtem Gerät getestet: Jens' Tisch-Test
entscheidet (echte OCR-Qualität, Auswahl-UI, Sperr-Anzeige).
Sonst nichts angefasst: Startanimation 2 s, Design/Liquid Glass,
Farb-Reihenfolge, Scroll, Foil-Schimmer, Sortierfenster,
Drive-Sync-Schutz, Preis-Nachladen, Export, Detail unverändert
(Detail-„+“ und Suche löschen nur die Scan-Sperre). Manueller
Offline-Build wie bisher (Gradle-Daemon scheitert hier). Verifiziert:
Version 1.17/Code 18, gleiches Paket de.jens.magiccollection, gleiche
Debug-Signatur wie 1.16 (Zertifikat-SHA-256 6544c946…fa7e, Update über
1.16 erhält Daten/Drive), nur Kamera+Internet (+ interne
AndroidX-Signatur-Permission), zipalign OK, Dex-Scan: fehlende
Klassen identisch zu 1.16 (25, nur Annotations- und
Android-Runtime-Klassen), ScanBlock/selectionScroll/Sperr-Text im
Dex bzw. den Ressourcen. APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-17.apk, 27.629.653 Bytes, SHA-256
4fbfbf94eb96f9920b959a1a723e55f87fa97a81a85ff688376ddff5f05ba6fa.

## v1.18 (Monkey Cage: keine Endlos-Schleife + Sprache der Karte)
Jens' Test (21.12.2026): englische Karte Monkey Cage J22 787, Name
sicher gelesen, Nummer als „J22 2“ verlesen, 70 Versuche, Auswahl
zeigte den deutschen Affenkäfig. Jetzt umsetzen, englische Karte als
englische einloggen.

Ursachen: Die Korrektur-Stufe verlangte Edit-Distanz ≤1 zur Nummer
(„2“→787 sind 3), der Artwork-Pfad Margin ≥10 (J22/MMQ-Artwork ist
ähnlich), danach wiederholten sich Forced-Lookups alle 1,5 s und die
Auswahl wurde bei jedem Lookup neu ausgegeben – Versuche Richtung
70. Dazu lieferte die Namenssuche nur deutsche Drucke (lang:de
zuerst, dann Abbruch) und jeder Treffer wurde in den deutschen Druck
umgewandelt, also Affenkäfig statt Monkey Cage.

Neu: Sicherer Name (≥3× exakt) + konsistent gelesenes Set als
Hinweis: Gibt es genau einen Druck dieses Namens in dem Set und
keinen anderen Druck mit der gelesenen Nummer, ist die Edition
eindeutig und wird eingeloggt (symmetrisch: eindeutige Nummer bei
verlesenem Set). Zeigt die gelesene Edition auf eine echte andere
Karte (J22 2 = Angelic Cub), muss zusätzlich das Artwork die
gehaltene Karte bestätigen (Abstand ≤18; gemessen: gleiche Karte
verschoben 7–14, de/en derselben Edition 6, Monkey Cage gegen
Angelic Cub 38, J22 gegen MMQ 16) – ein sicherer Name überstimmt
keine konsistent gelesene echte Edition ohne Artwork. Sonst
Auswahl genau einmal und Ruhe: keine weiteren Lookups/Auswahlen bei
gleicher Lesung, bis Lesung/Karte sich ändert oder Jens „Jetzt
erkennen“ tippt; Episoden-Deckel 10 Versuche. Diagnose-Zeile zeigt
Grund, Ruhe-Status und Versuche der Episode.

Sprache: Der gelesene Name bestimmt sie (Monkey Cage = en,
Affenkäfig = de; gedruckter DE/EN-Code entscheidet bei identischem
Namen, sonst Deutsch als bisheriger Standard). Namenssuche lädt
deutsche und englische Drucke parallel, decide() führt sie je
Edition zusammen, Auswahl (mit EN/DE-Kennzeichen) und gespeicherte
Karte sind in der erkannten Sprache, neues Feld lang=de/en in
collection.json/magic-sammlung.json (Alt-Einträge ohne lang bleiben
unverändert), Detail zeigt Englisch/Deutsch, CSV-Export nutzt lang.
Deutsche Karten bleiben deutsch, Preis-Nachladen vom englischen
Druck unverändert. Gleiche-Karte-Sperre ignoriert die Sprache
(gleiches Set+Nummer), bleibt persistent.

Simulation mit echtem ScanLogic-Code (tools/ScanSim.java, 150-ms-
Frames, 600 ms Lookup): 46/46, Adds gesamt 44, falsche/Duplikat-
Adds 0. Neu u. a.: Monkey Cage J22 „2“ mit Artwork englisch
eingeloggt bei 1.350 ms, 4 Lookups, 0 Auswahlen; Artwork schwach
Auswahl einmal englisch (3 Lookups), Tap loggt englisch;
Affenkäfig J22 „2“ deutsch; Eingefroren CSP „2“ deutsch CSP 35
(750 ms, 2 Lookups); Monkey Cage XXX 787 englisch J22; identische
Fehl-Lesung XXX 999 über 200 Frames: Auswahl 1×, 4 Lookups, Ruhe,
Wechsel geht; mehrdeutige Editionen Auswahl 1×; gleiche Edition
englisch nach deutsch gesperrt; identischer Name mit EN-/DE-Code;
Wechsel englisch→deutsch. Alle 35 Alt-Tests weiter grün, Auswahlen
jetzt 1× statt bis 5×. Echte Scryfall-Daten geprüft (Monkey Cage
J22 787 en 1,43 € / MMQ 307 en, Affenkäfig de ohne Preis, J22 2 =
Angelic Cub). Sammlung nur lesend geprüft, unverändert: 64 Karten
(62 Einträge), 37,70 €, Monkey Cage ist bereits als deutscher
Affenkäfig J22 787 drin (ohne lang-Feld, nicht angefasst); Drive-
Datei nicht überschrieben. Nicht auf echtem Gerät getestet: Jens'
Test entscheidet (echte OCR/Artwork-Distanz auf seinem Tisch).
Web-App in dieser Runde nicht nachgezogen (Parität offen).
Sonst nichts angefasst: Startanimation 2 s, Liquid Glass, Farb-
Reihenfolge Weiß/Blau/Rot/Schwarz/Grün/Farblos, Bündigkeit, Scroll,
Foil, Sortierfenster, Drive-Sync-Schutz, Preise, Export, Detail.
Manueller Offline-Build wie bisher. Verifiziert: Version 1.18/
Code 19, gleiches Paket de.jens.magiccollection, gleiche Debug-
Signatur wie 1.17 (Zertifikat-SHA-256 6544c946…fa7e, Update über
1.17 erhält Daten/Drive), nur Kamera+Internet (+ interne
AndroidX-Signatur-Permission), zipalign OK, Dex-Scan: fehlende
Klassen identisch zu 1.17 (25, nur Annotations- und Android-
Runtime-Klassen). APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-18.apk, 27.633.749 Bytes, SHA-256
af28879af73d48f2eb3157c8339a0057bd589096122da6db10b70d21eb4d1de4.

## v1.19 (Transparenz hinter der Filterleiste wie Web-App)
Jens (22.12.2026, „Jetzt umsetzen“): Die Web-App hat beim
Hochscrollen eine Transparenz hinter den Filtereinstellungen
(Karten scheinen dahinter durch); die APK soll das auch haben,
damit beide identisch aussehen. Bisher lag das Kartenraster in
der APK unterhalb der AppBar und nie darunter, Karten konnten
also gar nicht durchscheinen. Neu: Raster läuft bildschirmfüllend
hinter der AppBar (activity_main, Raster vor der AppBar im
CoordinatorLayout, kein appbar_scrolling_view_behavior mehr);
MainActivity setzt das obere Raster-Padding auf die volle
AppBar-Höhe + 6 dp, sodass die ersten Karten im Ruhezustand
unter Titel+Filter sitzen und beim Scrollen unter die
angeheftete Filterleiste gleiten. Die Filterleiste nutzt das
neue glass_panel_sticky (~60 % Füllung statt 78–85 %, hellere
Glas-Kante), Buttons/Farbzellen behalten ihre dunkleren
Füllungen, Hinweistext jetzt Creme mit Schatten – lesbar über
heller Kartenkunst. Hinter dem wegscrollenden Titelblock liegt
ein fast deckender header_scrim, damit Karten nicht hinter
Logo/Gesamtwert/Drive durchscheinen (nur die Filterleiste ist
transparent, wie in der Web-App). Ehrlich wie bisher: kein
echter Backdrop-Blur in Android-Views, Karten scheinen
unverschwommen durch. Keine Funktions-/Datenänderung, Scanner
unangetastet. Verifiziert: Version 1.19/Code 20, gleiches Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, gleiche
Debug-Signatur wie 1.18 (Zertifikat-SHA-256 6544c946…fa7e),
nur Kamera+Internet (+ interne AndroidX-Signatur-Permission),
zipalign OK, Dex-Scan identisch zu 1.18 (nur die Android-
Runtime-Klasse org/xmlpull/v1/XmlPullParser fehlt wie bisher).
Sammlung vorher/nachher unverändert (80 Einträge, 82 Karten,
46,66 €, Drive verbunden). Nicht auf echtem Gerät getestet.

## v1.20 (gemeinsames Scrollen wie Web-App)
Jens' Test der 1.19 (22.12.2026, „Jetzt umsetzen“): Beim
Hochscrollen ging erst der Filter hoch, die Karten blieben unten
und kamen erst hoch, wenn der Filter oben angeheftet war.
Ursache: AppBarLayout verbrauchte die Nested-Scroll-Bewegung, um
zuerst den Titelblock einzuklappen, und ließ das Raster erst
danach scrollen – zweistufig statt gemeinsam wie in der Web-App
(sticky Filterleiste, Seite scrollt 1:1).
Neu: Kein AppBarLayout mehr. Der Kopfbereich (Titel+Drive+Filter)
ist ein schlichtes Overlay über dem bildschirmfüllenden Raster;
MainActivity verschiebt ihn um exakt die Scrolldistanz des
Rasters (akkumulierte dy aus dem OnScrollListener, Rücksetzen an
der Oberkante und nach Filter-/Sortierwechseln, Sync nach
Recreation), geklemmt auf die Höhe des Titelblocks. Dadurch
bewegen sich Titel, Filter und Karten vom ersten Pixel an
zusammen; ist der Titel weg, bleibt die transparente
Filterleiste oben angeheftet (8dp Abstand wie bisher) und die
Karten gleiten darunter hindurch. Kein Snap mehr (Web-App hat
keins). Keine Funktions-/Datenänderung, Scanner unangetastet,
Web-App unverändert. Verifiziert: Version 1.20/Code 21, gleiches
Paket de.jens.magiccollection, minSdk 26/targetSdk 34, gleiche
Debug-Signatur wie 1.19 (Zertifikat-SHA-256 6544c946…fa7e,
Update über 1.19 erhält Daten/Drive), nur Kamera+Internet
(+ interne AndroidX-Signatur-Permission), zipalign OK,
Dex-Scan: fehlende Klassen identisch zu 1.19 (nur Annotations-/
Android-Runtime-Klassen, keine neue), applyHeaderOffset im Dex.
Sammlung vorher/nachher unverändert (80 Einträge, 82 Karten,
46,66 €, Drive-Datei nicht überschrieben). Nicht auf echtem
Gerät getestet: Jens' Scroll-Test entscheidet. APK:
your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-20.apk, 27.638.001 Bytes, SHA-256
e7d8495d9938c6415403e34b3066df7c318acd5a1f8e46c86667d9226276fc91.

## v1.21 (Scan-Vorschauen, fixiertes Auswahlfeld, Blau mit Schimmer, manuell hinzufügen)
Jens (22.12.2026, drei Punkte + Hintergrund-Korrektur + manueller
Knopf, alle „Jetzt umsetzen“; Web-App parallel gleich, Parität):
1. Editions-Auswahl beim Scannen zeigt kleine Karten-Vorschauen
   (Kartenbilder, 3 pro Reihe) zum Antippen statt Namens-Buttons;
   nur Set, Nummer und Sprache klein darunter, damit gleiche
   Artworks unterscheidbar bleiben. Tap-Logik unverändert
   (languageVersion + Scanner.confirmSelection, Token/Sperre).
2. Auswahlfeld fixiert: konstante Panel-Höhe (348dp) mit intern
   scrollendem Vorschau-Raster, festem „Keine davon“-Button und
   fester Status-/Diagnose-/Button-Zone darunter (Status 44dp,
   Diagnose 42dp); der Added-Toast ist jetzt ein Overlay oben und
   schiebt das Feld nicht mehr hoch/runter.
3. Hintergrund: kein Orange-Braun mehr und kein Plainblau, sondern
   cooles Tiefblau mit Schimmer wie vorher das Orange: diagonaler
   Blau-Verlauf (#1D3A66 → #0D1E3A → #060D1A) plus geblurrte
   Eck-Glows (Gold-Akzent, Hellblau, Violett, Cyan), alle Flächen-
   Tokens (colors/themes/glass/sheets/scrim/splash) auf Tiefblau,
   Gold #F0C35C bleibt Magic-Akzent, Mana-/Seltenheitsfarben und
   Pergament-Textbox unverändert.
4. Klarer „Manuell hinzufügen“-Knopf in der Filterleiste (vorher
   „Suchen“): Kartenname eingeben (Suchen-Button oder Enter),
   Treffer als Vorschau-Raster (Bild, darunter Name/Set/Nummer/
   Preis), Antippen fügt genau diesen Druck hinzu, Dialog bleibt
   offen; manueller Add löst weiter die Gleiche-Karte-Sperre.
Scanner-Logik (Erkennung, keine zwei gleichen hintereinander,
Sprache, keine Endlos-Schleife) unangetastet. Zoom-Notiz aus den
offenen Notizen ausdrücklich NICHT umgesetzt.
Verifiziert: Version 1.21/Code 22, Paket de.jens.magiccollection,
minSdk 26/targetSdk 34, nur Kamera+Internet (+ interne AndroidX-
Signatur-Permission), zipalign OK, Signatur identisch zu 1.20
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: 25 fehlende Klassen, identisch zu 1.20 (nur
Annotations-/Android-Runtime-Klassen), neue Texte im Dex.
Sammlung nur lesend geprüft: vorher 80 Einträge/82 Karten/46,66 €,
nachher 79 Einträge/79 Karten/46,33 € (Gebirge TRK 324 ×3 während
des Baus entfernt, nicht durch diesen Build; Drive-Datei von hier
nicht überschrieben). Nicht auf echtem Gerät getestet: Jens'
Test entscheidet. APK: your_files/magic-kartensammlung-apk/
Magic-Kartensammlung-v1-21.apk, 27.638.001 Bytes, SHA-256
2a17cebb5eff6a710e252192d3cb5ddb8a6ee455c260c6aa1306a8dc8d50a8a7.

## v1.22 (Schimmer offen, nahtloser Kopf, schrumpfende Filterleiste, Plus, Kartenrückseite)
Jens (22.12.2026, Web-App parallel gleich, Parität): geöffnete App war
plain blau (Schimmer nur in der Startanimation), oberer Bereich
(Drive/Gesamtwert) anderes Blau mit harter Kante, Filterleiste soll
beim Runterscrollen halb so groß nur die sechs Symbole zeigen und
beim Hochscrollen wieder groß werden (flüssig, viele Frames),
manuell hinzufügen als Plus-Symbol neben „Scannen“ statt in den
Filtern, und viele schwarze Vorschauen beim manuellen Hinzufügen.
Ursache schwarz: Vorschau-Kacheln hatten schwarze Rückseite, solange
das (große) Bild lud oder fehlschlug; fehlgeschlagene Downloads
konnten sogar kaputt im Bild-Cache landen und blieben dann schwarz;
dazu haben manche Drucke bei Scryfall kein echtes Bild
(image_status placeholder/missing, z. B. 3 von 14 deutschen
Blitzschlag-Drucken). Jens' Regel: nie etwas erfinden, nie einen
anderen Druck zeigen – stattdessen die Rückseite einer Magic-Karte.
Neu: magic_background mit diagonalen Lichtbändern + stärkere Glows
(Schimmer auch geöffnet/beim Scrollen), header_scrim fading bis
transparent (keine harte Kante, gleiches Blau), Filterleiste
schrumpft/wächst wie Web (28dp Richtungsschwelle, 450ms Sperre,
Filterzustand bleibt, Raster-Padding bleibt auf voller Kopfhöhe,
kein Springen); Animation flüssig per ValueAnimator nur über
Clip-Bounds/Alpha/Translation (Hardware-Beschleunigung), ein
Layout-Wechsel nur am Anfang/Ende, nichts Schweres im
Scroll-Listener. Goldenes Plus neben „Scannen“ öffnet dasselbe
Manuell-hinzufügen-Blatt; Sortierung/Export bleiben in der
Filterleiste. Vorschauen (manuell, Scanner-Auswahl, Sammlung,
Detail): kleines Bild zuerst, gleicher Druck groß als Fallback,
placeholder/missing-Drucke ohne Bild-URL, Platzhalter ist die echte
Magic-Kartenrückseite (cards.scryfall.io/back.png, als
drawable-nodpi/card_back.jpg eingebettet), ImageLoader prüft
HTTP 200, cached nur dekodierbare Bilder und löscht kaputte
Cache-Einträge. Scanner-Logik unangetastet, Zoom-Notiz weiterhin
nicht umgesetzt.
Verifiziert: Version 1.22/Code 23, Paket de.jens.magiccollection,
minSdk 26/targetSdk 34, nur Kamera+Internet (+ interne AndroidX-
Signatur-Permission), zipalign OK, Signatur identisch zu 1.21
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: 25 fehlende Klassen, identisch zu 1.21 (nur
Annotations-/Android-Runtime-Klassen), card_back.jpg in der APK.
Sammlung nur lesend geprüft, vorher/nachher unverändert
(79 Einträge, 79 Karten, 46,33 €, savedAt gleich, Drive-Datei nicht
überschrieben). Nicht auf echtem Gerät getestet: Jens' Test
entscheidet (Schimmer, Kante, flüssiges Schrumpfen, Plus,
keine schwarzen Vorschauen). APK:
your_files/magic-kartensammlung-apk/Magic-Kartensammlung-v1-22.apk,
27.736.386 Bytes, SHA-256
1288ecb83a412ea9d17148647a7f020e92c2f0f2bfdaf189cad0571f16b64fcd.

## v1.23 (Cover-Regel korrigiert, Filter-Wachsen flüssig, Zoom-Notiz umgesetzt)
Jens (22.12.2026, Web-App parallel gleich, Parität): v1.22 war ein
Missverständnis – die Kartenrückseite ist nur Ersatz, wenn das Cover
nicht geladen werden kann, nicht für alle Karten; als Ersatz die
echte Rückseite einer Magic-Karte, kein erstelltes Bild. Außerdem
kam die Filterleiste beim Hochscrollen ohne flüssige Bewegung
zurück (sprang), und offene Notizen werden immer mit umgesetzt,
wenn etwas Neues gebaut wird (Zoom-Notiz).
Neu: parseCard löscht Bild-URLs nicht mehr bei image_status
placeholder/missing – das echte Cover dieses Drucks wird immer
gezeigt, wenn es ladbar ist (geprüft mit echten Scryfall-Daten:
Eingefroren CSP 35, Jhoiras Werkzeugkäfer ULG 128 und Seelenjagen
DST 14 sind placeholder, liefern aber ladbare Cover; ihre Einträge
in der Sammlung hatten die URLs noch). ImageLoader zeigt die
Rückseite nur noch bei fehlender URL oder echtem Ladefehler, nicht
während des Ladens und nie statt eines ladbaren Covers; ein
gecachtes Fallback-Bild desselben Drucks darf als Zwischenbild
stehen, bis das Primärbild da ist. Ersatz ist jetzt die originale
Scryfall-Kartenrückseite als PNG (cards.scryfall.io/back.png,
byte-identisch eingebettet als drawable-nodpi/card_back.png statt
des JPEGs aus 1.22, das davon abgeleitet war). Nie einen anderen
Druck zeigen, nie etwas erfinden.
Filter-Wachsen repariert: Ursache war, dass die volle Höhe per
getHeight() gemessen wurde, solange Hinweis-/Button-Zeile noch
GONE waren – „voll" war dann die geschrumpfte Höhe, die
Sofort-Anwendung griff und es sprang. Jetzt Zeilen zuerst VISIBLE,
volle Höhe explizit gemessen, Clip im selben Frame auf die
aktuelle Höhe gepinnt, dann flüssig animiert wie beim Schrumpfen
(320ms, nur Clip/Alpha/Translation, hardwarebeschleunigt);
Richtungswechsel mitten in der Animation läuft nahtlos weiter
(Generations-Guard gegen abgebrochene Vorgänger, Alpha aus der
echten Höhe).
Zoom (Notiz umgesetzt): In der Detailansicht nochmal auf die Karte
tippen öffnet Vollbild-Zoom in höchster Scryfall-Auflösung (png
desselben Drucks, aus der normal-URL abgeleitet und gegen die
Scryfall-API verifiziert; normal-Bild als Zwischenbild/Fallback),
Pinch zoomt weiter (bis 6x), Ziehen verschiebt, Tippen oder Zurück
schließt; Foil-Schimmer auch im Zoom.
Scanner-Logik unangetastet.
Verifiziert: Version 1.23/Code 24, Paket de.jens.magiccollection,
minSdk 26/targetSdk 34, nur Kamera+Internet (+ interne AndroidX-
Signatur-Permission), zipalign OK, Signatur identisch zu 1.22
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse, fehlende Klassen insgesamt
unverändert zu 1.22 (1204 inkl. Runtime-Klassen), ZoomImageView im
Dex, card_back.png (Original) in der APK. Sammlung nur lesend
geprüft, vorher/nachher unverändert (79 Einträge, 79 Karten,
46,33 €, savedAt gleich, Drive-Datei nicht überschrieben). Nicht
auf echtem Gerät getestet: Jens' Test entscheidet (Cover der drei
Karten, flüssiges Wachsen/Schrumpfen, Zoom). APK:
your_files/magic-kartensammlung-apk/Magic-Kartensammlung-v1-23.apk,
28.748.098 Bytes, SHA-256
adfac088054813da8861db8449f7ab343c8f727732eb2d4c6007add85e9970c3.

## v1.24 (MTG Collection, Englisch + Sprachauswahl, Zahnrad, Pfeil nach oben)
Jens (22.12.2026, Web-App parallel gleich, Parität): App heißt jetzt
„MTG Collection“ (Launcher-Name, Kopfzeile MAGIC-Schriftzug +
„COLLECTION“, Export „MTG Collection by Jens“,
mtg-collection.csv/.txt, APK-Datei MTG-Collection-v1-24.apk).
Paket de.jens.magiccollection, Signatur und Drive-Datei
magic-sammlung.json (inkl. app-Feld) unverändert, damit Update und
Sync erhalten bleiben.
Ganze App auf Englisch als Standardsprache (Buttons, Filter,
Sortierung, Export, Drive, Scanner inkl. Diagnosezeile/Auswahl,
Detailansicht, manuell hinzufügen, Hinweise/Fehler/Toasts);
Kartennamen/Kartentexte bleiben Sprache der Karte. Quelltexte sind
Englisch, L10n.java übersetzt sichtbare Texte per Phrasen-Ersetzung
(200 Phrasen, längste zuerst) in die gewählte Sprache.
Einstellungen: kleines Zahnrad oben rechts, scrollt mit dem
Kopfbereich weg (Jens-Korrektur, nicht fixiert); Sprachauswahl mit
Flagge vor jedem Namen (🇬🇧 English, 🇩🇪 Deutsch, 🇪🇸 Español,
🇫🇷 Français, 🇮🇹 Italiano, 🇵🇹 Português, 🇳🇱 Nederlands,
🇯🇵 日本語), Auswahl gespeichert, Standard Englisch.
Rechts kleiner Pfeil nach oben (nur sichtbar, wenn nicht ganz
oben), tippen scrollt sanft ganz nach oben.
App-Symbol unverändert echtes goldenes Planeswalker-Symbol
(Launcher + rund + alle Größen, kein Stern, keine Spielkarten);
Startanimation unverändert offizieller MAGIC-Schriftzug, 2s,
Schimmer nur über dem Schriftzug, kein Kreis.
Offene Notizen: keine (Zoom-Notiz war in 1.23 umgesetzt).
Verifiziert: Version 1.24/Code 25, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet (+ interne AndroidX-Signatur-Permission), zipalign OK,
Signatur identisch zu 1.23 (Zertifikat-SHA-256 6544c946…fa7e,
Update erhält Daten/Drive), Dex-Scan: keine fehlende App-Klasse,
L10n im Dex, einzige neue fehlende Klasse
java/util/function/ToIntFunction (Android-Runtime, API 24+).
Sammlung nur lesend geprüft, vorher/nachher unverändert
(79 Einträge, 79 Karten, 46,33 €, savedAt gleich, Drive-Datei
nicht überschrieben). Nicht auf echtem Gerät getestet: Jens' Test
entscheidet (Name/Icon, Englisch, Zahnrad scrollt weg,
Sprachauswahl mit Flaggen, Pfeil nach oben). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-24.apk,
28.784.962 Bytes, SHA-256
8831eae4948304be88d1f4224edc3bd8e96a79c0f718c50bf9f69dc1632c4f2a.

## v1.25 (echte Mini-Flaggen, Euro/US-Dollar-Auswahl)
Jens (22.12.2026, Web-App parallel gleich, Parität): Die Flaggen vor
den Sprachen in den Einstellungen waren auf seinem POCO nur zwei
Buchstaben (GB, DE, ...), weil die Schrift des Handys
Regionalindikator-Paare nicht zu Flaggen-Emojis zusammensetzt. Jetzt
liegen echte kleine Flaggenbilder in der APK
(res/drawable-nodpi/flag_*.png, gerendert aus Noto Color Emoji,
tools/make_flag_images.py) und stehen als Mini-Symbol vor jedem
Sprachnamen; keine Buchstaben mehr.
Zusätzlich im Optionsmenü (Zahnrad) Auswahl Euro (€) oder US-Dollar
($) für die Preise, gespeichert, Standard Euro. Preise und
Gesamtwert in der gewählten Währung aus den echten Scryfall-Preisen
(eur/eur_foil bzw. usd/usd_foil, neue Felder priceUsd/priceUsdFoil),
nichts umgerechnet oder erfunden; fehlt der Preis in der gewählten
Währung, steht ehrlich „–“ und er wird wie bisher aus dem englischen
Druck nachgeladen (beide Währungen zusammen). Gilt für Sammlung,
Detailansicht, manuell hinzufügen, Scanner-Anzeige, Sortierung nach
Preis und Text-Export (CSV ohne Preise unverändert).
Offene Notizen: keine (Zoom-Notiz war in 1.23 umgesetzt).
Verifiziert: Version 1.25/Code 26, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+Internet
(+ interne AndroidX-Signatur-Permission), zipalign OK, Signatur
identisch zu 1.24 (Zertifikat-SHA-256 6544c946…fa7e, Update erhält
Daten/Drive), Dex-Scan: keine fehlende App-Klasse, fehlende Klassen
25 wie in 1.24 (nur Annotations-/Android-Runtime-Klassen, keine
neue), alle acht Flaggenbilder in der APK. Sammlung nur lesend
geprüft, vorher/nachher unverändert (79 Einträge, 79 Karten,
46,33 €, savedAt gleich, Drive-Datei nicht überschrieben). Nicht
auf echtem Gerät getestet: Jens' Test entscheidet (Flaggen als
Bilder, Währungswechsel Euro/US-Dollar). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-25.apk,
28.814.266 Bytes, SHA-256
883c398839b9b6936982d8c044d7616047fb603da3eb5ff74dcce7de4db5c98d.

## v1.26 (blaue Dialoge statt Android-Grau, gerade Flaggen)
Jens (22.12.2026, „Jetzt umsetzen“): In der App soll nicht das
Android-eigene graue Auswahlfenster kommen, alles im blauen Style
wie in der Web-App (Beispiel Einstellungen, in der Web-App schön,
in der APK hässlich grau). Alle sieben AlertDialogs ersetzt durch
eigene blaue Dialoge (showBlueDialog/showBlueMessage in
MainActivity, glass_dialog_bg: tiefblau mit Schimmer, Glasfläche,
Goldakzente, Material 3): Einstellungen (Sprache/Währung),
Drive-Konflikt, Drive laden bestätigen, Absturz-Meldung, Karte
löschen, manuell hinzufügen, Export-Auswahl. Sortier- und
Detail-Sheet waren schon blaue Glas-Sheets. Zusätzlich graue
Toasts durch blaue Snackbar ersetzt (MainActivity + Scanner;
„hinzugefügt“ steht jetzt als Statuszeile im Manuell-Dialog), und
alertDialogTheme/materialAlertDialogTheme im Theme als
Sicherheitsnetz blau. System-Fenster (Ordnerwahl, Teilen-Menü)
bleiben Android-System und sind nicht stylebar. Funktion überall
unverändert, Scanner-Logik unangetastet.
Flaggen in den Einstellungen jetzt gerade Rechtecke statt
geschwungen: echte Flaggenbilder von flagcdn.com (tools/
make_flag_images.py, 228px breit, echtes Seitenverhältnis, inkl.
Wappen bei ES/PT), dünne helle Kante (flag_border_bg), damit
Weißanteile auf Blau sichtbar bleiben.
Offene Notizen: keine (Zoom-Notiz war in 1.23 umgesetzt; im
Detail-File steht sie noch als offen, ist aber erledigt).
Verifiziert: Version 1.26/Code 27, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet (+ interne AndroidX-Signatur-Permission), zipalign OK,
Signatur identisch zu 1.25 (Zertifikat-SHA-256 6544c946…fa7e,
Update erhält Daten/Drive), Dex-Scan: keine fehlende App-Klasse,
fehlende Klassen 25 wie in 1.25 (nur Annotations-/Android-
Runtime-Klassen, keine neue), alle acht geraden Flaggenbilder und
glass_dialog_bg in der APK, kein AlertDialog/Toast.makeText mehr
im Code. Sammlung nur lesend geprüft, vorher/nachher unverändert
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch, Drive-Datei
nicht überschrieben). Nicht auf echtem Gerät getestet: Jens' Test
entscheidet (Einstellungen blau + gerade Flaggen, Export, manuell
hinzufügen, Löschen-Bestätigung). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-26.apk,
28.818.517 Bytes, SHA-256
55a1e584d8150cadaf99a658083960ebdd5df1d78936fe0fd220385f4caeb566.

## v1.27 (Sortierung nach Typ, Typ-Emblem, Gesamtwert-Notiz)
Jens (22.12.2026, „Jetzt umsetzen“, Web-App parallel gleich,
Parität): Sortieren nach den verschiedenen Typen wie Spontanzauber,
Kreatur und Hexerei, und die Karten sollen oben links ein kleines
Emblem haben, das den Typ darstellt. Neue Sortier-Option „Type
(Creature, Instant, Sorcery …)“ im Sortier-Auswahlfenster;
Reihenfolge Kreatur, Spontanzauber, Hexerei, Artefakt,
Verzauberung, Planeswalker, Land, Schlacht, andere Typen,
unbekannt zuletzt; innerhalb eines Typs volle Typzeile, dann Name
A–Z. Typ nur aus der echten Scryfall-Typzeile (printed_type_line/
type_line, deutsch oder englisch, CardTypes.java; Artefaktkreatur
zählt als Kreatur, Artefaktland als Land); fehlt sie bei alten
Einträgen, lädt die Hintergrund-Ergänzung sie vom englischen Druck
derselben Edition nach, sonst ehrlich kein Emblem und ans Ende,
nie geraten. Typ-Emblem oben links auf jeder Sammlungskachel (und
in der Detailansicht): kleine goldene Symbole auf tiefblauer
Scheibe mit Goldrand (Pfote=Kreatur, Blitz=Spontanzauber,
Mond/Stern=Hexerei, Zahnrad=Artefakt, Funken=Verzauberung,
echtes Planeswalker-Symbol, Berg/Sonne=Land, Schild=Schlacht,
Edelstein=anderer Typ).
Offene Notiz mit umgesetzt (Jens' Regel: Notizen beim nächsten
Bauen immer mit einbeziehen): Gesamtwert oben unter MTG COLLECTION
etwas fetter, zählt am Anfang (nach der Startanimation) in ca.
2,5 Sekunden von 0 auf den echten Gesamtwert hoch, dazu
Sparkle-Effekt (goldene/weiße Sterne über dem Wert, SparkleView);
Endwert immer exakt der Sammlungswert, auch wenn Preise/Drive
währenddessen nachladen. Weitere offene Notizen: keine
(Zoom-Notiz war in 1.23 umgesetzt).
Scanner-Logik unangetastet, an der Web-App nichts geändert.
Verifiziert: Version 1.27/Code 28, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet (+ interne AndroidX-Signatur-Permission), zipalign OK,
Signatur identisch zu 1.26 (Zertifikat-SHA-256 6544c946…fa7e,
Update erhält Daten/Drive), Dex-Scan: keine fehlende App-Klasse,
fehlende Klassen identisch zu 1.26 (nur Annotations-/Runtime-
Klassen), CardTypes/SparkleView im Dex, alle Typ-Embleme in der
APK. Typ-Erkennung/Sortierung auf dem Desktop gegen Fixtures
(deutsch/englisch, Artefaktkreatur, Standardland, DFC, leer)
getestet, alle Fälle ok; Jens' echte Sammlung: 36 Kreaturen,
18 Artefakte, 10 Länder, 8 Spontanzauber, 5 Hexereien,
2 Verzauberungen, keine Karte ohne Typ. Sammlung nur lesend
geprüft, vorher/nachher unverändert (79 Einträge, 79 Karten,
46,33 €, savedAt identisch, Drive-Datei nicht überschrieben).
Nicht auf echtem Gerät getestet: Jens' Test entscheidet
(Typ-Sortierung, Embleme oben links, fetter Gesamtwert mit
Hochzählen/Sparkle). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-27.apk,
28.835.657 Bytes, SHA-256
dcccd02ee686c30827c99ccea84e9a83685e031b0079d0b0f4be1bd301c4912f.

## v1.28 (Absturz-Reparatur: SparkleView-Konstruktor)
Jens meldete am 22.12.2026 per Screenshot: „MTG Collection wird
wiederholt beendet“ auf seinem POCO X7 Pro. Ursache: Die neue
SparkleView (1.27, Sparkle über dem Gesamtwert) steht in
activity_main.xml, hatte aber nur den Ein-Argument-Konstruktor
(Context). Der LayoutInflater kann eine Custom View aus XML nur
über (Context, AttributeSet) erzeugen, also warf setContentView
bei jedem Start eine InflateException und die App wurde
wiederholt beendet, bevor die Sammlung oder die eingebaute
Absturzmeldung erscheinen konnte. Reparatur ohne
Funktionsverlust: SparkleView hat jetzt alle drei Konstruktoren;
Sparkle-Zeichnen, Hochzählen (ca. 2,5 s, fetter Gesamtwert) und
Typ-Embleme fangen Fehler ab und zeigen dann Sammlung/exakten
Gesamtwert ohne Effekt statt abzustürzen; kein Hochzählen mehr
beim Zerstören der Activity; CardTypes ohne Regex-Split
(manueller Wort-Scan, kein ICU-Muster-Risiko) und mit
Fehlerfänger (unbekannter Typ = kein Emblem, nie geraten).
Typ-Sortierung, Typ-Emblem oben links, blaue Dialoge, gerade
Flaggen, Einstellungen Sprache/Währung, Zoom und Scanner-Regeln
unverändert; Scanner-Logik unangetastet, an der Web-App nichts
geändert. Offene Notizen: keine neuen (Gesamtwert-Notiz war in
1.27 umgesetzt, Zoom in 1.23).
Verifiziert: Version 1.28/Code 29, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet (+ interne AndroidX-Signatur-Permission), zipalign OK,
Signatur identisch zu 1.27 (Zertifikat-SHA-256 6544c946…fa7e,
Update erhält Daten/Drive), SparkleView mit
(Context, AttributeSet)-Konstruktor in der gebauten Klasse
geprüft (javap), alle Layout-Custom-Views haben diesen
Konstruktor, Dex-Scan: keine fehlende App-Klasse, fehlende
Klassen 25 wie in 1.27 (nur Annotations-/Runtime-Klassen, keine
neue), Typ-Embleme/Flaggen/glass_dialog_bg/card_back in der APK.
Sammlung nur lesend geprüft, vorher/nachher unverändert
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (App öffnen, Startanimation,
Gesamtwert zählt hoch mit Sparkle, Sammlung sichtbar; beim
ersten Start kann die eingebaute Absturzmeldung den alten
1.27-Absturz zeigen – OK antippen). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-28.apk,
28.839.753 Bytes, SHA-256
d7b3509523e510a0e97bfb196a7c1528699c3fd528ed8abb6c08186a716a39d9.

## v1.29 (Leere Sammlung repariert: Sparkle-Höhe)
Jens meldete am 22.12.2026 per Screenshot: App 1.28 startet, zeigt
MAGIC-Schriftzug, „SAMMLUNG“ (seine gewählte Sprache Deutsch),
Gesamtwert 46,33 €, Zahnrad, „Scannen“ und Plus – aber keine Anzahl,
kein Drive-Bereich, keine Filter, keine Karten. „Mehr kommt nicht“.
Ursache: Der Rahmen um den Gesamtwert war wrap_content hoch, die
unsichtbare SparkleView darin aber match_parent. Eine einfache View,
die mit AT_MOST gemessen wird, nimmt die ganze verfügbare Höhe, also
dehnte sich die unsichtbare Sparkle-Schicht über den ganzen
Bildschirm und schob Anzahl, Drive-Panel, Filterleiste und
Kartenraster unter den Bildschirmrand; das Grid-Top-Padding
(Kopfhöhe) schob die Karten zusätzlich weg. Reparatur ohne
Funktionsverlust: Gesamtwert-Rahmen fest 48dp hoch (im kompilierten
Layout geprüft), SparkleView deckelt ihre gemessene Höhe defensiv
auf 64dp, Grid-Top-Padding auf 65 % Bildschirmhöhe gedeckelt,
refresh() fängt Fehler ab und zeigt eine ehrliche blaue Meldung
statt Leere, Kopf/Filter werden bei jedem refresh sichtbar gesetzt.
Typ-Sortierung, Typ-Emblem, blaue Dialoge, gerade Flaggen,
Einstellungen Sprache/Währung, Zoom und Scanner-Regeln unverändert;
Scanner-Logik unangetastet, Web-App unverändert. Offene Notizen:
keine neuen (Gesamtwert-Notiz in 1.27, Zoom in 1.23 umgesetzt).
Verifiziert: Version 1.29/Code 30, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet, zipalign OK, Signatur identisch zu 1.28
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
48dp-Rahmen im kompilierten Layout, SparkleView im Dex,
Flaggen/card_back/glass_dialog_bg in der APK. Sammlung nur lesend
geprüft, vorher/nachher gleicher Stand (79 Einträge, 79 Karten,
46,33 €, savedAt identisch, Drive-Datei nicht überschrieben).
Nicht auf echtem Gerät getestet: Jens' Test entscheidet (App
öffnen, Karten sichtbar, scrollen, Filter, Zahnrad). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-29.apk,
28.839.753 Bytes, SHA-256
778989c1d7ef1ce3720505e12999502e1a8625e0b68e52ec92f12ab9be485e69.

## v1.30 (Typ-Embleme als Filter mit Legende)
Jens (22.12.2026): Die Typ-Embleme auf den Karten sind sehr gut und
sollen anklickbar als Filter unter den Farben stehen, etwas kleiner,
mit Legende. Umgesetzt: Unter der Farb-Filterreihe steht eine Reihe
mit den neun Typ-Emblemen (Kreatur, Spontanzauber, Hexerei,
Artefakt, Verzauberung, Planeswalker, Land, Schlacht, Anderer Typ),
kleiner als auf den Karten. Antippen zeigt nur diesen Typ (goldener
Ring + Häkchen), nochmal antippen hebt ihn auf; mehrere Typen
kombinieren sich wie eingeschlossene Farben und wirken zusammen mit
dem Farb-Filter. Nicht ausgewählte Embleme sind gedimmt. Darunter die
Legende (Emblem + Typname in der App-Sprache, drei pro Zeile); sie
zeigt sich nur in der vollen Filterleiste, die geschrumpfte Leiste
behält Farben + Typ-Embleme, damit beide Filter beim Scrollen
benutzbar bleiben; Schrumpfen/Wachsen weiter flüssig (Clip/Alpha).
Typ nur aus der echten Scryfall-Typzeile, unbekannter Typ ohne
Emblem und nur ohne Typ-Filter sichtbar, nichts erfunden. Hinweis-
und Leertext angepasst, neue Texte in allen acht App-Sprachen.
Scanner-Logik unangetastet, Web-App parallel gleich gebaut. Offene
Notizen: keine neuen (Gesamtwert-Notiz in 1.27, Zoom in 1.23
umgesetzt; beide stehen im Detail-File noch als erledigt vermerkt).
Filterlogik auf dem Desktop gegen Jens' echte Typzeilen getestet:
Kreatur 36, Kreatur+Spontanzauber 44, aufgehoben wieder 79.
Verifiziert: Version 1.30/Code 31, Label „MTG Collection", Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet, zipalign OK, Signatur identisch zu 1.29
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan ohne fehlende App-Klasse (fehlende Nicht-Plattform-Klassen
11 wie in 1.29, nur Annotations-/Runtime-Klassen),
buildTypeFilterRow im Dex, Typ-Embleme/Flaggen/card_back/
glass_dialog_bg in der APK. Sammlung nur lesend geprüft,
vorher/nachher gleicher Stand (79 Einträge, 79 Karten, 46,33 €,
savedAt identisch, Drive-Datei nicht überschrieben).
Nicht auf echtem Gerät getestet: Jens' Test entscheidet (Emblem
antippen = nur dieser Typ, nochmal antippen = alle, Legende
lesen, scrollen). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-30.apk,
28.839.753 Bytes, SHA-256
d1b3dee6a7be2c98ff3ebf8f65ff24145c07d9f62cb5c2111dc646ceff4dbcde.

## v1.31 (Typname direkt unter dem Emblem, keine separate Legende)
Jens' Korrektur (22.12.2026, „Jetzt umsetzen“): Mit Legende meinte
er nicht das Drunterschreiben „Legende“, sondern das Symbol etwas
größer und darunter schreiben, was damit gemeint ist. Umgesetzt:
Die separate Legende (drei pro Zeile) aus 1.30 ist entfernt; die
neun Typ-Embleme stehen jetzt in zwei Reihen zu fünf Spalten unter
den Farben, das Emblem größer als in 1.30 (Zelle bis 46 dp statt
max. 36 dp, Symbol ca. 34 dp statt ca. 22 dp) und der Typname in
der App-Sprache direkt darunter (z. B. Pfote → „Kreatur“, Blitz →
„Spontanzauber“; lange Namen wie Verzauberung/Planeswalker
zweizeilig/trennend statt abgeschnitten, feste Namenshöhe, damit
beide Reihen bündig bleiben). Kein Wort „Legende“, keine
Überschrift. Filterlogik wie 1.30: Antippen (Emblem oder Name)
zeigt nur diesen Typ (goldener Ring + Häkchen, Name gold/fett),
nochmal antippen hebt auf, mehrere Typen und Farb-Filter
kombinierbar, nicht ausgewählt gedimmt (Emblem und Name). Typ nur
aus der echten Scryfall-Typzeile, nichts erfunden. Schrumpfende
Filterleiste weiter flüssig: Die Namen klappen mit animierter
Höhe weg (zweite Emblemreihe gleitet mit, kein Sprung), geschrumpft
bleiben Farben + beide Emblemreihen sichtbar und antippbar;
Wachsen umgekehrt, auch Richtungswechsel mitten in der Animation.
Scanner-Logik unangetastet, Web-App/Rust-Client parallel gleich
korrigiert (Parität), an ihnen hier nichts geändert. Offene
Notizen: keine neuen (Gesamtwert-Notiz in 1.27, Zoom in 1.23
umgesetzt).
Verifiziert: Version 1.31/Code 32, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet, zipalign OK, Signatur identisch zu 1.30
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse, fehlende Klassen identisch
zu 1.30 (nur Annotations-/Runtime-Klassen), buildTypeFilterRow/
setTypeLabelFold im Dex, kein typeLegend mehr,
Typ-Embleme/Flaggen/card_back/glass_dialog_bg in der APK.
Sammlung nur lesend geprüft, vorher/nachher identisch
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (größere Embleme mit Name
darunter lesbar, Emblem/Name antippen = nur dieser Typ, nochmal
= alle, scrollen: Namen klappen flüssig weg, Embleme bleiben
antippbar). APK:
your_files/magic-kartensammlung-apk/MTG-Collection-v1-31.apk,
28.843.849 Bytes, SHA-256
9bc01e2e167e4f4300e0ac82d000226a0a99543884c183e8dcbcfdd77f48e495.

## v1.32 (Typ-Symbole etwas kleiner, Hinweistext entfernt)
Jens (23.12.2026, „Jetzt umsetzen“): „Die Symbole für Kreatur,
Spontanzauber etc. müssen doch etwas kleiner sein und das mit Farbe
antippen nur einmal diese Farbe zweimal Farbe ausschließen und so
der Text kann weg.“ Umgesetzt: Typ-Embleme in der Filterleiste
etwas kleiner als in 1.31 (Zelle bis 38 dp statt 46 dp, Symbol
ca. 27 dp statt ca. 34 dp), Typname weiter direkt darunter lesbar,
Filterlogik und schrumpfende Leiste unverändert (Namen klappen weg,
Embleme bleiben antippbar). Der Hinweistext zum Farbe-Antippen
(„Farbe antippen: 1× nur diese Farbe · 2× Farbe ausschließen ·
3× neutral …“) ist komplett entfernt (Layout, Code und
Übersetzungen). Scanner-Logik unangetastet, Web-App/Rust-Client
parallel gleich korrigiert (Parität), an ihnen hier nichts
geändert. Offene Notizen: keine neuen (Gesamtwert-Notiz in 1.27,
Zoom in 1.23 umgesetzt).
Verifiziert: Version 1.32/Code 33, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet, zipalign OK, Signatur identisch zu 1.31
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse, referenzierte Klassen
identisch zu 1.31, Typ-Embleme/Flaggen/card_back/glass_dialog_bg
in der APK, kein filterHint mehr.
Sammlung nur lesend geprüft, vorher/nachher gleicher Stand
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (Embleme etwas kleiner mit Name
darunter, kein Hinweistext mehr unter den Filtern, Emblem
antippen = nur dieser Typ, scrollen: Leiste schrumpft flüssig).
APK: your_files/magic-kartensammlung-apk/MTG-Collection-v1-32.apk,
28.839.753 Bytes, SHA-256
45d9e561c5838d8973dd204aaac116d85fa095fbe1bca2f2abab2fae614b37dc.

## v1.33 (Drive-Sync in den Einstellungen, Typ-Symbole in den Farb-Lücken)
Jens (23.12.2026, „Jetzt umsetzen“): „Die Drive-Synchronisierung
sollte eigentlich in den Einstellungen sein und da dann nochmal
einfach einen Reiter mit Language also Sprachen Währung und Sync.
mit Drive.“ Umgesetzt: Kein Drive-Panel mehr auf der Hauptansicht.
Die Einstellungen (Zahnrad) haben drei Reiter: Language (Sprachen
mit Flaggen), Currency (Währung Euro/US-Dollar) und Sync (Google
Drive: Status, Drive verbinden, In Drive speichern, Aus Drive
laden). Drive-Sync-Funktion selbst unverändert, nur Ort/Reiter;
ausgewählter Reiter gold, andere Glas, alles im blauen Stil.
Dazu Jens: „Die Symbole wie Kreatur, Spontanzauber, Hexerei sollen
genau passend in den Lücken zwischen den Farben sein … genau
zwischen den beiden Farben genau gerade runter ist dann die Mitte
von dem Kreaturentyp.“ Die fünf Typ-Spalten sind jetzt exakt auf
die fünf Lücken zwischen den sechs Farben zentriert (Spaltenbreite
= Farb-Zelle + Lücke, Reihe um eine halbe Farb-Zelle eingerückt),
Typname weiter direkt darunter. Bei schmalem Fenster (auch
Split-Screen) schrumpfen Farb- und Typ-Zellen unter die bisherigen
Mindestgrößen, statt aus dem Rahmen zu ragen; bei Fenster-
Größenänderung werden beide Filterreihen neu aufgebaut
(Filterzustand bleibt). Scanner-Logik unangetastet,
Web-App/Rust-Client parallel gleich korrigiert (Parität), an ihnen
hier nichts geändert. Offene Notizen: keine neuen
(Gesamtwert-Notiz in 1.27, Zoom in 1.23 umgesetzt).
Verifiziert: Version 1.33/Code 34, Label „MTG Collection“, Paket
de.jens.magiccollection, minSdk 26/targetSdk 34, nur Kamera+
Internet, zipalign OK, Signatur identisch zu 1.32
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse, fehlende Nicht-Plattform-
Klassen identisch zu 1.32 (nur Annotations-/Runtime-Klassen),
showSettings/settingsDriveButton/typeColumnWidthsPx im Dex,
kein Drive-Panel mehr im Layout, Typ-Embleme/Flaggen/card_back/
glass_dialog_bg in der APK. Geometrie rechnerisch geprüft
(Fensterbreiten 200–800 dp): Spaltenmitten bis auf Rundung
(< 1,3 px) exakt auf den Farb-Lücken, alles im Rahmen.
Sammlung nur lesend geprüft, vorher/nachher identisch
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (Hauptansicht ohne Drive-Panel,
Zahnrad: Reiter Language/Währung/Sync, Sync-Status und Buttons,
Typ-Symbole mittig unter den Farb-Lücken).
APK: your_files/magic-kartensammlung-apk/MTG-Collection-v1-33.apk,
28.835.657 Bytes, SHA-256
01a4540b2d52f916d2a2a0aaeb8edda8f0864c63d61ffaedf51764644cd45841.

## v1.34 (Sparkle sichtbar, elf Sprachen, elf Währungen, feste Fenster, Filterrahmen)
Jens (23.12.2026, „Jetzt umsetzen“): 1) Sparkeln beim Geld am
Anfang: Der Gesamtwert zählt jetzt erst nach dem Wegfall der
Startanimation sichtbar in ca. 2,5 s von 0 auf den echten Wert
hoch (sanftere Kurve statt Sprung am Anfang, Wert auf
0…Gesamtwert geklemmt, nie negativ, Endwert exakt der echte
Gesamtwert), Sparkle-Sterne größer/heller und um den Wert
konzentriert, über dem Text. 2) Original Magic-Symbol geprüft:
Launcher (adaptiv + rund + alle Größen) und Planeswalker-Typ-
Emblem sind das echte goldene Planeswalker-Symbol (Scryfall-
{PW}-Pfad), Kopfzeile/Startanimation der offizielle MAGIC-
Schriftzug; kein Ersatzsymbol gefunden. 3) Wieder elf Sprachen
wie die Webversion: English, Deutsch, Español, Français,
Italiano, Português, 日本語, 한국어, Русский, 简体中文,
繁體中文 (Nederlands wie in der Webversion nicht mehr dabei;
eine gespeicherte nl-Wahl fällt auf Englisch zurück), mit
echten geraden Flaggen-Rechtecken (flagcdn wie bisher: GB, DE,
ES, FR, IT, PT, JP, KR, RU, CN, TW). Alle 248 Textzeilen in
allen elf Sprachen gefüllt (MTG-Begriffe wie Webversion;
Close/Cancel/Export/Search/Raritäten/Währungsnamen ergänzt),
Zahlenformat folgt der App-Sprache. 4) Einstellungsfenster
immer gleich groß (feste Höhe, Inhalt scrollt intern), auch
beim Reiterwechsel Language/Währung/Sync; Sprache antippen
schließt/startet nichts mehr neu, sondern übersetzt Fenster
und Hauptansicht an Ort und Stelle — keine Verschiebung.
5) Detailfenster beim Karte-Antippen liegt jetzt über allem,
auch über dem Filter (voll ausgefahrenes Sheet mit
Abdunkelung statt Teil-Peek). Dazu Jens' Screenshot
(„Über den Karten ist der Rahmen von dem Filter“): Die
Schrumpf-Animation animiert jetzt die echte Panelhöhe statt
nur Clip-Bounds (der Rahmen selbst endet an der animierten
Höhe), und das Kartenraster wird exakt an der Unterkante des
Filterrahmens geclippt — Karten liegen nicht mehr unter dem
Rahmen, auch beim Scrollen/Schrumpfen, Leiste bleibt flüssig.
Dazu elf größte Standard-Währungen im Reiter Währung (EUR,
USD, JPY, GBP, AUD, CAD, CHF, CNY, HKD, NZD, SEK). Ehrlich:
Echte Scryfall-Preise gibt es nur in Euro und US-Dollar; in
den anderen neun zeigt jeder Preis und der Gesamtwert „–“
mit Symbol, nichts wird umgerechnet, Hinweis steht im
Währungs-Reiter in allen elf Sprachen. Scanner-Logik
unangetastet, Web-App/Rust-Client parallel gleich korrigiert
(Parität), an ihnen hier nichts geändert. Offene Notizen:
keine neuen (Gesamtwert-Notiz in 1.27 umgesetzt und hier
sichtbar repariert, Zoom in 1.23).
Verifiziert: Version 1.34/Code 35, Label „MTG Collection“,
Paket de.jens.magiccollection, minSdk 26/targetSdk 34, nur
Kamera+Internet, zipalign OK, Signatur identisch zu 1.33
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse (fehlende Klassen nur
Annotations-/Runtime-Klassen), updateGridClip/
setFilterPanelHeight/hasRealPrices und alle elf Flaggen,
card_back, glass_dialog_bg, type_planeswalker in der APK,
Übersetzungstabelle 248 Zeilen × 11 Sprachen ohne Lücke.
Sammlung nur lesend geprüft, vorher/nachher identisch
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (Start: Wert zählt mit
Sparkle hoch und endet exakt; Zahnrad: elf Sprachen mit
Flaggen antippen ohne Verschiebung, Reiterwechsel gleiche
Fenstergröße, elf Währungen; Karte antippen: Detail über
allem; scrollen: Filterrahmen endet über den Karten).
APK: your_files/magic-kartensammlung-apk/MTG-Collection-v1-34.apk,
28.885.048 Bytes, SHA-256
27325842a8d08d97100b5abfc61a0308bed9ec3551b2bb1e39c914b576fbeb68.
Ergebnis: `build/manual/MTG-Collection-v1-34.apk` (Debug-signiert).

## v1.35 (Betrag mit Schlagschatten und dezentem 3D-Effekt)
Jens (23.12.2026, „Jetzt umsetzen“): „die Schrift von der
Währung noch einen kleinen Schlagschatten haben und ein bisschen
3D Effekt haben so ganz dezent. Also der Betrag.“ Umgesetzt nur
für den Gesamtwert-Betrag oben (neue TotalValueTextView statt
plain TextView, gleiche 30sp/fett/Gold/tnum): Der Betrag wird in
gestapelten Durchgängen gezeichnet — blasse Lichtkante 0,8dp über
den Buchstaben, zwei dunkelbronze Kanten-Kopien 0,6/0,9dp und
1,1/1,8dp nach unten/rechts (Extrusion), darüber der goldene
Betrag mit kleinem weichen Schlagschatten (Radius 3dp, Versatz
0,8/2,2dp, Schwarz mit Alpha 102). clipChildren=false am festen
48dp-Rahmen, damit der Schatten nicht an der TextView-Grenze
abgeschnitten wird. Hochzählen/Sparkle aus 1.34 unverändert
(ca. 2,5s, nie negativ, Endwert exakt der echte Gesamtwert),
Scanner-Logik unangetastet, Web-App/Rust-Client parallel gleich
korrigiert (Parität), an ihnen hier nichts geändert. Offene
Notizen: keine neuen (Gesamtwert-Notiz in 1.27 umgesetzt und in
1.34 sichtbar repariert, Zoom in 1.23).
Verifiziert: Version 1.35/Code 36, Label „MTG Collection“,
Paket de.jens.magiccollection, minSdk 26/targetSdk 34, nur
Kamera+Internet, zipalign OK, Signatur identisch zu 1.34
(Zertifikat-SHA-256 6544c946…fa7e, Update erhält Daten/Drive),
Dex-Scan: keine fehlende App-Klasse, fehlende Nicht-Plattform-
Klassen 11 wie in 1.34 (nur Annotations-/Runtime-Klassen), keine
neue fehlende Klasse, TotalValueTextView im Dex und im
kompilierten Layout (30sp, fett, Gold, clipChildren=false),
card_back/glass_dialog_bg/type_planeswalker in der APK.
Sammlung nur lesend geprüft, vorher/nachher identisch
(79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Nicht auf echtem Gerät
getestet: Jens' Test entscheidet (App öffnen: Betrag zählt mit
Sparkle hoch, endet exakt, und hat kleinen Schlagschatten mit
dezentem 3D; danach steht der Betrag ruhig mit demselben
Effekt). APK: your_files/magic-kartensammlung-apk/
MTG-Collection-v1-35.apk, 28.885.048 Bytes, SHA-256
a3bea4045bd744137797d2d061e7a52cfde9ab3055f33ca4b0efd8967d74b4bc.
Ergebnis: `build/manual/MTG-Collection-v1-35.apk` (Debug-signiert).

## v1.36 (Filterrahmen riesig leer – Reparatur)
Jens' Screenshot vom 23.12.2026 01:25 Uhr (APK 1.35): Unter der
ersten Typ-Symbolreihe stand eine riesige leere Glasfläche bis
zum unteren Bildschirmrand, zweite Typ-Reihe, Sortieren/Export
und die Karten waren fast unsichtbar darunter geschoben.
Ursache in einfachen Worten: Der unsichtbare Abstandhalter links
in jeder Typ-Reihe (er sorgt dafür, dass die Embleme genau unter
den Lücken zwischen den Farben sitzen) hatte keine feste Höhe.
Android misst so eine leere Fläche dann mit der ganzen
verfügbaren Bildschirmhöhe – dieselbe Falle wie die unsichtbare
Sparkle-Fläche in 1.28. Dadurch wurde die erste Typ-Reihe
bildschirmhoch und alles darunter landete unterhalb des
Bildschirms. Reparatur: Abstandhalter mit fester Höhe 1px
(MainActivity.buildTypeFilterRow), sonst nichts geändert:
Filterrahmen nur so hoch wie sein Inhalt (Farben, zwei
Typ-Reihen in den Farb-Lücken, Sortieren/Export), endet sauber
über den Karten, Karten direkt darunter sichtbar, Schrumpfen/
Scrollen flüssig wie bisher, Embleme antippbar. Elf Sprachen/
Währungen, Einstellungen fest gleich groß, Detail über Filter,
Betrag Hochzählen/Sparkle/Schlagschatten/3D, Original-Symbol
und Scanner-Logik unverändert. Offene Notizen: keine neuen
(Gesamtwert-Notiz in 1.27 umgesetzt, Zoom in 1.23).
Verifiziert: Version 1.36/Code 37, Label „MTG Collection“,
Paket de.jens.magiccollection, minSdk 26/targetSdk 34, nur
Kamera+Internet (plus interne AndroidX-Signatur-Permission),
zipalign OK, Signatur identisch zu 1.35 (Zertifikat-SHA-256
6544c946…fa7e, Update erhält Daten/Drive), buildTypeFilterRow
im Dex, Flaggen/card_back/glass_dialog_bg/type_planeswalker
in der APK. Sammlung nur lesend geprüft, vorher/nachher
identisch (79 Einträge, 79 Karten, 46,33 €, savedAt identisch,
Drive-Datei nicht überschrieben). Ehrlich nicht auf echtem
Gerät getestet: Jens' Test entscheidet (1.36 über 1.35
installieren, App öffnen: Filterrahmen endet direkt unter
Sortieren/Export, Karten gleich darunter sichtbar; scrollen:
Leiste schrumpft flüssig, Embleme bleiben antippbar).
APK: your_files/magic-kartensammlung-apk/
MTG-Collection-v1-36.apk, 28.885.048 Bytes, SHA-256
2e6a15c4c11d4bfef7704251251e7ac914de3665ec936728eb90252868b02e9d.
Ergebnis: `build/manual/MTG-Collection-v1-36.apk` (Debug-signiert).

## v1.38 (vollständiges MAGIC-Logo, gleiche Nummer wie Rust)
Offene Notiz mit einbezogen: „M im Magic-Titel beschädigt“
(Jens, 23.12.2026) – beim alten Wortmarken-Bild fehlte am M
unten rechts ein Stück. APK und Rust nutzen jetzt dasselbe
vollständige MAGIC-Logo wie die Web-Version (mit transparentem
Rand, nichts abgeschnitten). Versionsnummer 1.38/Code 39,
damit Release, Dateinamen und App-Anzeige dieselbe Nummer
haben wie die Rust-Version 1.38 (Zoom-Absturz-Reparatur:
Klick neben ein Fenster schließt alle Fenster). Scanner-Logik
unangetastet. Offene Notiz „Glas-Effekt bei Typ-Symbolen zu
krass“ bleibt offen (in Rust seit 1.37 dezenter, in Web/APK
nicht verifiziert).
