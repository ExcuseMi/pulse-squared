# Google Play: drafts and checklist

Drafts for a possible Play listing. Nothing here is submitted, and it is not a decision to publish.

- [listing.en.md](listing.en.md), [listing.nl.md](listing.nl.md): store listing texts.
- [data-safety.md](data-safety.md): answers for the Data safety form.
- [permissions.md](permissions.md): permission declarations, background location texts and video script, SMS.
- [../privacy.md](../privacy.md): privacy policy draft.

## Why consider it
A Play install is not hit by Play Protect's block on first installs from a file, nor by restricted settings
([install guide](../INSTALL.md)).

## Checklist
Account
- [ ] Play Console developer account: one-time USD 25, identity check, a public developer name and email
  ([required information](https://support.google.com/googleplay/android-developer/answer/13628312)).
- [ ] A personal account made after 13 November 2023 must first run a closed test with at least 12 testers who stay
  opted in for 14 days in a row, then apply for production access (review usually up to 7 days). The rule names a
  closed test, not internal testing; a tester who opts out and in again starts a new 14 days
  ([testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)). Google's page
  covers personal accounts only; an organization account needs a registered organization (D-U-N-S number).

Build
- [ ] A Play build: no updater (no REQUEST_INSTALL_PACKAGES), with Google Play services; SEND_SMS in or out
  ([permissions.md](permissions.md)).
- [ ] App bundle (.aab) and Play App Signing
  ([help](https://support.google.com/googleplay/android-developer/answer/9842756)). Decide the key: upload the
  existing release key to Play (Play and GitHub installs then update each other, and Google holds a copy of the
  key), or let Google make a new one (a GitHub install must be removed before a Play install).
- [ ] Target API level current ([rule](https://support.google.com/googleplay/android-developer/answer/11926878));
  the app targets SDK 37.

App content (Play Console)
- [ ] Privacy policy URL ([User Data](https://support.google.com/googleplay/android-developer/answer/10144311)).
- [ ] Data safety form ([data-safety.md](data-safety.md)).
- [ ] Sensitive permissions: background location with video, SMS if kept, full screen intent, foreground service
  types ([permissions.md](permissions.md)).
- [ ] Health apps declaration and Health Connect reasons.
- [ ] Ads: none. Target audience: 18 and over (or 13 and over). Content rating questionnaire. Not a news, government
  or financial app.
- [ ] In-app disclosures before the prompts: background location (Google's wording), notification access.
- [ ] Review access: the reviewer has no watch. Give notes and a video of the app with a watch
  ([prepare for review](https://support.google.com/googleplay/android-developer/answer/9859455)).

Listing
- [ ] Texts EN and NL, icon 512x512, feature graphic 1024x500, screenshots without Casio logos or watch photos.
- [ ] Contact email and website.

## Risks
- Trademark: a companion app that names Casio models. The texts say "for Casio H5600 watches" and "unofficial";
  Casio can still file a complaint.
- JavaScript plugins from GitHub repositories and the Device and Network Abuse policy ([permissions.md](permissions.md)).
- The background location and SMS declarations are reviewed by hand and can be refused.
- Finding 12 testers who stay in for 14 days.
