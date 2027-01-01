# Messages on the G-Shock H5600

What the watch does with a message, what the app can and cannot change, and what we do not know yet. Measured on one
GBX-H5600 in December 2026 and January 2027; other H5600 models should behave the same, but that is mostly not checked.
Last change: 2027-01-01.

Marks: **[seen]** on the watch or in the app's logs, **[manual]** in Casio's manual, **[likely]** fits what we saw, not proven.

## The list on the watch
- **The app can only add.** Nothing it sends takes a line away or changes its text. **[seen]**
- Sending the same message again, under the same id, gives a second line. **[seen]**
- "Changed" and "deleted" from the phone only mark the line as read: the message icon goes, the line stays. **[seen]**
- You can delete one line or all of them on the watch itself.
- The list holds 10 messages; the oldest drops out. **[manual]**
- The newest to arrive is on top, whatever time it carries. **[seen]**
- New messages do not move the line you are looking at, on a calm connection. **[seen]**
- **The list is empty after a new connection.** **[seen]** That is, when the watch reconnects by itself; after a connection
  you start with a button it is not checked. The app then sends the current messages again: silent, oldest first, marked as read.
- While you are away from the phone you can still read the list: it empties only when the watch connects again. **[seen]**

## The message icon
- It comes on with a new message, also a silent one, and stays on after the pop-up closes or you read the message on the
  watch. **[seen, also on a GM-H5600]**
- The watch does not tell the phone that you opened a message, so the app cannot turn the icon off at that moment. **[seen]**
- It goes off when the app marks every new message as read. One unread message keeps it on. **[seen]**

## Vibration
| | Vibrates | Lines in the list |
|---|---|---|
| Message, silent | no | 1 |
| Message with an alert | about 1 second **[manual]** | 1 |
| Incoming call with an alert | 20 seconds, stops by itself **[seen]** | 1, with a phone icon |
| The same message with an alert 3 times | 3 times | 3 |

- **Only a new message vibrates.** Changing one does not, also when it asks for an alert. So every extra buzz costs a line;
  there is no vibrate command without a message that we know of.
- A call stops at once when the app sends its delete, or when you press Light. Other buttons were not tried. **[seen]**
- The app hears nothing of that button. **[likely]**
- A call that is stopped by the app's delete is marked as read. One that runs its full 20 seconds leaves the icon on. **[seen]**
- Messages and a second call that come in during a ring are not lost; all end up in the list. **[seen]**
- A call sent about a second after the watch connected did not vibrate once. **[seen once]** The app waits for the setup.
- With sound on for calls, the watch also beeps during a ring. "Vibration only" for calls stops that. **[seen]**

## Pop-up size
- **Simple:** a small box over the clock, two lines. **Full:** the whole screen, up to four lines. Both come up by themselves. **[seen]**
- The lines are the app or sender, the title (on two lines when it is long) and the text. An empty part is left out. In the
  list itself you see only the icon, the date and time, and the first word. **[seen]**
- The app can change the size. While the watch is busy (measuring, exercise, an alert on screen) the change waits, once about
  90 seconds. **[seen]**

## What the app does with this
- **Three choices:** Only in the list (silent), Buzz (one alert), Ring like a call (one call of up to 20 seconds). One line each. The
  older patterns with two or three buzzes put the same message in the list two or three times.
- **A phone call that rings** (also a chat app's) follows the routine's choice for calls. Ring like a call: type 1, the
  default. Buzz: type 2 with an alert. Only in the list: type 2 without one. Each is one add and, when the phone stops
  ringing, one delete, which marks the line as read and does not vibrate. A call is never sent again on a new connection.
- **During a LifeLog or workout read** (20 to 26 seconds, about 110 times a day) every message waits until the read is over,
  except a call that rings and its delete: they go between two frames of the read, as in Casio's app. In the read's opening
  they wait for the watch's first answer, 2 seconds at most. A wake-up buzz that waits ahead of the call still holds it.
  **Not yet proven on a real watch.** The read confirms only what it has whole, so a read that breaks is done again.
- **`3D 10`, `11`, `12`, `20` from the watch** (pause or stop) hold everything, a call too, until `3D 00`, `01` or `02`. The App
  log says each change ("notifications: the watch pauses them ...").
- Type 2 is "missed call" in Casio's app. On the watch it is a phone icon with our own words: the caller and, for the phone's
  own calls, "Incoming call". **[seen, with our test texts]**
- **Wake-up alarm:** calls of 20 seconds with 4 seconds between them, so one line per ring, until you stop it on the phone.
- **Its own messages** start with their title instead of the app's name, because the first word is what the list shows.
- A phone notification that is posted again with new text is a new line; the old one stays.

## Not known
- Whether a type 2 line looks the same as a type 1 line next to it, and which of the watch's sound settings (calls or
  notifications) it follows.
- Whether the list also empties on a connection you start with a button.
- What the watch's own Do Not Disturb does with a call.
- Whether the watch shows the message types for news, health, location and others in a useful way.
- The exact length of a normal buzz.

## In the protocol
- Characteristic `0x0030`, write without response, every byte inverted. The watch never answers on it.
- Frame: id (4 bytes, low byte first), event (0 add, 1 changed, 2 delete), flags (1 = alert), type, time as text
  (`20270101T132000`), then app, title, subtitle and text, each with a 2-byte length. Limits: 40, 40, 40 and 250 bytes.
- Delete: id, `02`, then 25 zero bytes. Three other forms did the same. **[seen]**
- Types the app uses: 0 other (social apps too), 1 incoming call (only for a ring), 2 missed call (a call with one buzz or none), 4 chat, 5 calendar, 6 mail. 3 is voicemail.
- Use flags 0 and 1 only. Shortly after a test with another value the watch was back at factory settings; whether that was
  the cause is not proven.
- `0x3D`: commands from the watch (`3D 01` start, `3D 11` pause while a setting is open) and the message settings. Read with
  `3D 30`; written with `3D 31` (text direction) or `3D 32` (quiet times and pop-up size). Pop-up size is index 16: 0 Simple, 1 Full.
- `0x42`: sound and vibration per event, a sound mask and a vibration mask; bit 0 is calls.
- `0x28`: a bit says that the watch is busy. It is also on while an alert is on the screen.
- Code: `AppNotificationIO.kt` and `LinkNotifications.kt` in the library, `WatchNotifications.kt` in the app.
