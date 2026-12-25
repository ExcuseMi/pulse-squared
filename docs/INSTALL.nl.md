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
4. Open Pulse Squared en [voeg je horloge toe](#je-horloge-toevoegen).

Doet de link niets? Tik in Obtainium op App toevoegen, plak `https://github.com/ExcuseMi/pulse-squared` en zet
"APK's filteren met reguliere expressie" (in het Engels: "Filter links by regex") op `pulse-squared-[0-9.]+\.apk$`
(standaard) of `-foss\.apk$` (foss).

Beide versies zijn met dezelfde sleutel ondertekend. Je kunt dus later wisselen zonder gegevens te verliezen.

## Route 2: de APK downloaden
1. Download op de [releasepagina](https://github.com/ExcuseMi/pulse-squared/releases) `pulse-squared-<versie>.apk`
   (of de `-foss.apk`).
2. Open de app Bestanden (Samsung: Mijn bestanden), ga naar Downloads en tik daar op de APK. Op sommige telefoons
   wordt een APK die je vanuit de browser opent geblokkeerd, zie het volgende deel.
3. Sta installeren vanuit deze bron toe als Android erom vraagt en tik op Installeren.

## "App geblokkeerd om je apparaat te beschermen"
In sommige landen kan Google Play Protect de installatie blokkeren van een app die meldingen kan lezen, als de APK
vanuit een browser, een chatapp of een bestandsbeheerder wordt geopend. Pulse Squared leest meldingen om ze op je
horloge te tonen, dus deze regel kan de app treffen. Welke wegen geblokkeerd worden, verschilt per telefoon en in de
tijd. Het venster heeft mogelijk geen knop "toch installeren". Het zegt niet dat de app schadelijk is; Google
beschrijft de regel [hier](https://developers.google.com/android/play-protect/warning-dev-guidance).

Wat je kunt proberen, het makkelijkste eerst:
1. Gebruik Obtainium (route 1).
2. Open de APK vanuit de app Bestanden in plaats van de browser (route 2, stap 2).
3. Zet Play Protect even uit voor de installatie: in de Play Store hebben de instellingen van Play Protect een
   schakelaar "Apps scannen met Play Protect" (de weg erheen verschilt per versie). Installeer de app en zet de
   schakelaar weer aan. Doe dit alleen voor een APK die je hebt [gecontroleerd](#controleer-of-de-apk-echt-is).
4. Met een computer: `adb install pulse-squared-<versie>.apk`.

Op Samsung-telefoons houdt "Automatische blokkering" (als die aan staat) installaties van buiten de Play Store en
Galaxy Store tegen. Zet het uit voor de installatie in Instellingen, onder Beveiliging en privacy (de woorden
verschillen per telefoon).

## Toegang tot meldingen is grijs ("Beperkte instelling")
Op Android 13 en nieuwer krijgt een app die uit een bestand is geïnstalleerd pas toegang tot meldingen nadat je dat
één keer toestaat.

1. Maak in Pulse Squared de routine "Telefoonmeldingen op het horloge" (Routines > Ideeën) en zet ze aan. Tik dan op
   Toestaan naast Toegang tot meldingen op de pagina Machtigingen (App-instellingen > Machtigingen; de melding "Android
   blokkeert iets dat je gebruikt" op Vandaag opent ze ook). Android opent zijn schakelaar voor toegang tot meldingen
   van Pulse Squared; zet die aan. Je krijgt de melding "Beperkte instelling". Tik op OK. (Deze stap is nodig: het
   menu-item hieronder verschijnt pas daarna.)
2. Open Pulse Squared in Instellingen > Apps van Android.
3. Tik rechtsboven op de drie puntjes > "Beperkte instellingen toestaan" en bevestig met je pincode of vingerafdruk.
4. Ga terug naar Pulse Squared en tik opnieuw op Toestaan naast Toegang tot meldingen.

De woorden en de weg naar deze pagina's verschillen per telefoon.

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

Android weigert een update die met een andere sleutel is ondertekend, ook via Obtainium.

## Updates
- Obtainium kijkt of er nieuwe versies zijn en biedt ze aan.
- De standaardversie kijkt ook zelf: een stip op de instellingenknop meldt dat een update klaarstaat, en
  App-instellingen > Over installeert die met één tik. De eerste keer vraagt Android één keer of Pulse Squared apps
  mag installeren ("Onbekende apps installeren"): sta dat toe. De foss-versie heeft geen eigen updater.

## Van een testversie naar stabiel
Je gegevens, instellingen en de koppeling met je horloge blijven. Logboek delen en hulp op afstand zitten niet in de
stabiele versie, en updates komen daarna van de stabiele versies. Het kan alleen als de nieuwste stabiele versie hetzelfde
versienummer heeft als je testversie of een hoger: Android weigert een oudere app over een nieuwere.

- Met de knop: App-instellingen > Over > Overstappen op stabiel, in testversies die hem hebben. De app zegt wat er
  gebeurt, downloadt de standaard-APK, controleert die en laat Android hem installeren.
- Met de hand: download `pulse-squared-<versie>.apk` (niet de pre-release `testing`) zoals in route 2 en installeer die
  over de testversie heen.

Verwijder de testversie nooit eerst: dan ben je je gegevens kwijt. Is de stabiele versie nog ouder, houd dan de testversie
en wacht op de volgende stabiele.

## Je horloge toevoegen
1. Tik in Pulse Squared op "Hoe zet je het horloge in koppelmodus". De app toont de stappen voor de GBX-H5600. Voor
   een ander model vul je het 4-cijferige modulenummer van de achterkant van het horloge in en tik je op "Handleiding
   openen" voor de handleiding van Casio.
2. Staat het horloge in koppelmodus, tik dan op "Horloge toevoegen" en kies het horloge in de lijst van Android.
3. Het horloge verbreekt de eerste verbinding één keer. Komt het niet terug, verbind dan één keer vanaf het horloge;
   de app laat zien hoe.

Bronnen: het linkformaat van Obtainium: [Obtainium-wiki, Deep Links](https://wiki.obtainium.imranr.dev/deep_links/) en
[BADGING.md](https://github.com/ImranR98/apps.obtainium.imranr.dev/blob/main/BADGING.md).
