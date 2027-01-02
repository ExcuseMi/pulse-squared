# Sleep on the G-Shock H5600

What the watch records, what the app does with it, and what we do not know yet. Measured on one GBX-H5600 over about
three weeks; other H5600 models should behave the same, but that is not checked. Last change: 2027-01-01.

Marks: **[seen]** in the app's logs or on the watch, **[manual]** in Casio's manual, **[likely]** fits what we saw, not proven.

## When you get a night
- The watch needs about 4 hours from falling asleep to waking up. **[manual]** Shorter nights did not come. **[seen]**
- Falling asleep very late with a restless stretch later can also give no night. **[likely]**
- Without a night the watch closes the day with an empty record, sent after midnight. **[seen]**
- The sleep recording hours can be 12 hours at most; the watch moves the end of a longer period itself. Sleep that runs on
  after the end still counts. **[seen]** What happens with sleep before the start is not known.
- The watch keeps its data for 3 days. **[manual]**

## What is in a night
| Value | Needs earlier nights |
|---|---|
| Start, end, time asleep, stages | no |
| Sleep score | no |
| Sleep rating (1 to 5) | yes |
| Nightly Recharge: status, level, nervous system | yes |
| Your usual heart rate, variability and breathing | yes |

- Nightly Recharge needs at least 3 nights in the last 28 days, last night included. **[manual]**
- **After a reset of the watch** the nights gave a score and times, while the rating, the recharge and the usual values were
  empty. **[seen]** The reset most likely cleared the earlier nights, so they come back after about 3 nights. **[likely]**
- The sleep rating was back on the second night after the reset, with the recharge and the usual values still empty. **[seen]**
- Without usual values the byte of the usual heart rate holds 160: a leftover, not a rate. The app leaves it out. **[seen]**

## Empty sleep items on the watch
The Custom face has three: Sleep time, Sleep score and level, Sleep rating.
- The night above, without a rating: **Sleep time** showed the right time, the other two were an empty box, and Nightly
  Recharge said NO DATA. **[seen]**
- **Reading the night with the app does not clear it:** Sleep time still showed 45 minutes after the read. **[seen]**
- Sleep score and level stays empty although there is a score, most likely because its level is the missing rating.
  **[likely]** Still to check: that it shows after a read on a night that has a rating.
- The app cannot write a score or a night to the watch.
- Casio says results can take 1 to 2 hours after waking up. **[manual]** In the nights we saw, the record was complete 5 to
  53 minutes after waking.

## How the app reads a night
- The watch sends its data in blocks. The app checks each block and confirms it; a confirmed block is not sent again, one
  that is not confirmed comes again at the next read. **[seen]**
- The app reads about every 15 minutes, and every few minutes after the wake-up alarm until the night is in.
- Readiness, the morning message, Health Connect and the routines with "last night read" start from that read. Settings held
  for the quiet night go out after it.
- The watch has a "data waits" flag (0x28, last byte, bit 0). Mostly it came on after a read that broke off, or after hours
  without one. It does not say that a night is ready. **[seen]**

## Considered and dropped
Leaving the night on the watch for a while (a fixed time, until the flag, or a button): it would delay readiness and the morning
message and bring nothing back, because the empty values are missing in the watch's own record.

## In the protocol
- `0x5A`: one record of 55 bytes per day with the values above. `0x53`: the stages, 2016 bytes per night. "No data" is all ones,
  or all ones minus one. Byte layout: `H5600SleepDecoder.kt` in the library.
- `0x13`: the sleep recording hours. `0x4F`: usual bedtime and wake-up. `0x51`: the Custom face's item.
