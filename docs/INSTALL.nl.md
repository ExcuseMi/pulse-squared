# Pulse Squared installeren

English: [INSTALL.md](INSTALL.md)

Pulse Squared staat niet in Google Play. Je installeert de app vanaf de
[GitHub-releases](https://github.com/ExcuseMi/pulse-squared/releases) van dit project. Nodig: Android 8 of nieuwer en
een DW-H5600, GBX-H5600 of GM-H5600.

## Route 1 (aanbevolen): Obtainium
[Obtainium](https://obtainium.imranr.dev/) is een gratis app die apps rechtstreeks van hun releasepagina installeert
en bijwerkt.

1. Installeer Obtainium vanaf [de eigen pagina](https://obtainium.imranr.dev/).
2. Tik op je telefoon op een van deze links en bevestig het toevoegen in Obtainium:

   | Versie | Wat je krijgt | Link |
   |---|---|---|
   | Standaard | Alles, met de eigen updater van de app en Google Play-services | [Toevoegen aan Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.excusemi.pulsesquared%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FExcuseMi%2Fpulse-squared%22%2C%22author%22%3A%22ExcuseMi%22%2C%22name%22%3A%22Pulse%20Squared%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22pulse-squared-%5B0-9.%5D%2B%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D) |
   | Foss | Alleen vrije software: geen Google Play-services, geen eigen updater, geen slaapdetectie door de telefoon | [Toevoegen aan Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.excusemi.pulsesquared%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FExcuseMi%2Fpulse-squared%22%2C%22author%22%3A%22ExcuseMi%22%2C%22name%22%3A%22Pulse%20Squared%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22-foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D) |

3. Tik in Obtainium op Installeren. Android vraagt één keer of Obtainium apps mag installeren: sta dat toe.
4. Open Pulse Squared en voeg je horloge toe.

Doet de link niets? Tik in Obtainium op App toevoegen, plak `https://github.com/ExcuseMi/pulse-squared` en zet
"APK's filteren met reguliere expressie" op `pulse-squared-[0-9.]+\.apk$` (standaard) of `-foss\.apk$` (foss).

Beide versies zijn met dezelfde sleutel ondertekend. Je kunt dus later wisselen zonder gegevens te verliezen.

## Route 2: de APK downloaden
1. Download op de [releasepagina](https://github.com/ExcuseMi/pulse-squared/releases) `pulse-squared-<versie>.apk`
   (of de `-foss.apk`).
2. Tik niet op de download in de browser. Open de app Bestanden (Samsung: Mijn bestanden), ga naar Downloads en tik
   daar op de APK.
3. Sta installeren vanuit deze bron toe als Android erom vraagt en tik op Installeren.

Sommige telefoons en landen blokkeren deze route, zie het volgende deel.

## "App geblokkeerd om je apparaat te beschermen"
In sommige landen (gezien in België) blokkeert Google Play Protect de eerste installatie van een app die vanuit een
browser, een chatapp of een bestandsbeheerder wordt geopend en die meldingen kan lezen. Pulse Squared leest meldingen
om ze op je horloge te tonen en valt dus onder deze regel. Het venster heeft geen knop "toch installeren". Het zegt
niet dat de app schadelijk is; Google beschrijft de regel
[hier](https://developers.google.com/android/play-protect/warning-dev-guidance).

Wat je kunt doen, het makkelijkste eerst:
1. Gebruik Obtainium (route 1).
2. Open de APK vanuit de app Bestanden, niet vanuit de browser (route 2, stap 2).
3. Zet Play Protect even uit voor de installatie: Play Store > je profielfoto > Play Protect > tandwiel > zet "Apps
   scannen met Play Protect" uit. Installeer de app en zet de schakelaar weer aan. Doe dit alleen voor een APK die je
   hebt [gecontroleerd](#controleer-of-de-apk-echt-is).
4. Met een computer: `adb install pulse-squared-<versie>.apk`.

Alleen de eerste installatie wordt geblokkeerd. Updates van de geïnstalleerde app gaan gewoon door.

Op Samsung houdt "Automatische blokkering" elke installatie van buiten de Play Store en Galaxy Store tegen. Zet het
uit voor de installatie: Instellingen > Beveiliging en privacy > Automatische blokkering.

## Toegang tot meldingen is grijs ("Beperkte instelling")
Op Android 13 en nieuwer krijgt een app die uit een bestand is geïnstalleerd pas toegang tot meldingen nadat je dat
één keer toestaat.

1. Zet in Pulse Squared de meldingen voor het horloge aan. Android opent de lijst Toegang tot meldingen; tik op Pulse
   Squared. Je krijgt de melding "Beperkte instelling". Tik op OK. (Deze stap is nodig: het menu-item hieronder
   verschijnt pas daarna.)
2. Open Instellingen > Apps > Pulse Squared (Pixel: Instellingen > Apps > Alle apps bekijken > Pulse Squared).
3. Tik rechtsboven op de drie puntjes > "Beperkte instellingen toestaan" en bevestig met je pincode of vingerafdruk.
4. Ga terug naar Pulse Squared en zet de meldingen opnieuw aan.

De lijst Toegang tot meldingen zelf, mocht je die nodig hebben:
- Pixel: Instellingen > Meldingen > Meldingen lezen, beantwoorden en beheren.
- Samsung: Instellingen > Meldingen > Geavanceerde instellingen > Toegang tot meldingen.

De pagina van Google: [Beperkte instellingen toestaan](https://support.google.com/android/answer/12623953?hl=nl).

## Controleer of de APK echt is
Elke release is met één sleutel ondertekend. SHA-256 van het ondertekeningscertificaat:

```
eec0c753e1e40a4ed27792936e7056b065db3d8d4c5948c6eed0c4ce9c9cc353
```

- Op de telefoon: installeer [AppVerifier](https://github.com/soupslurpr/AppVerifier), deel de APK ermee (of kies de
  geïnstalleerde app) en vergelijk. AppVerifier toont het pakket `io.github.excusemi.pulsesquared` en
  `EE:C0:C7:53:E1:E4:0A:4E:D2:77:92:93:6E:70:56:B0:65:DB:3D:8D:4C:59:48:C6:EE:D0:C4:CE:9C:9C:C3:53`.
- Op een computer (Android SDK build-tools): `apksigner verify --print-certs pulse-squared-<versie>.apk` en vergelijk
  de regel "Signer #1 certificate SHA-256 digest".
- Het `.sha256`-bestand naast elke APK is de controlesom van de download zelf: `sha256sum -c <bestand>.sha256`.

Obtainium en Android weigeren een update die met een andere sleutel is ondertekend.

## Updates
- Obtainium kijkt of er nieuwe versies zijn en biedt ze aan.
- De standaardversie kijkt ook zelf: een stip op de instellingenknop meldt dat een update klaarstaat, en
  App-instellingen > Over installeert die met één tik. De foss-versie heeft geen eigen updater.

Bronnen: het linkformaat van Obtainium: [Obtainium-wiki, Deep Links](https://wiki.obtainium.imranr.dev/deep_links/) en
[BADGING.md](https://github.com/ImranR98/apps.obtainium.imranr.dev/blob/main/BADGING.md).
