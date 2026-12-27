# Ahead, behind or moving with you

Every police-type hit (in-car WiFi, vehicle routers such as AirLink and Cradlepoint, Axon Bluetooth, plate cameras) gets a
direction while you drive, and a number out of 100 for how sure it is:

| Shown | Meaning |
|---|---|
| ▲ Ahead 82% | it is in front of you, parked, coming the other way or leading you |
| ▼ Behind you 97% | you passed it |
| ◆ With you 91% | it goes your way at about your speed; "ahead" or "behind" is added when it went past first |

- **It shows from the first second** there is more than a coin toss to say (55), and always says the likeliest of the three.
- **It stays.** No time limit of its own: as long as the hit is in the list (Settings › Scanning › off the list after), on the
  live card after a lock-on (up to a minute), on the radar, the device page and the car screens. While the hit isn't being
  heard it is paler.
- **It keeps being worked out,** once a second: from every new reading, from the silence, and from how you move. What was
  ahead turns to behind as you drive by where it was, heard or not; what looked parked turns to "with you" when it comes along.
- **Spoken** (voice alerts on) while the hit is heard, once the number is 80 or more, and again when the answer changes.

Settings › USB WiFi › Police hits: ahead, behind or with you.

## How it works

One antenna can't hear direction. Movement gives it away: something parked or oncoming gets stronger as you close on it and
fades once you passed, at the pace your own speed sets; something travelling with you hardly changes over a distance no
parked transmitter could be heard for.

`detect/AheadBehind.kt` follows one hit with 4,000 guesses at once (a particle filter): a place, a speed and a loudness each,
in four kinds (parked, oncoming, going your way at its own speed, staying with you). Every second each guess moves on, is
asked how strong it would sound where you are now, and gains or loses weight by how well that fits the reading, or the
silence. The weight ahead, behind and with you is the answer. Each kind and side is redrawn separately, so a less likely
story isn't lost by chance. Three things matter once it runs for minutes:

- **You turn off.** Parked guesses have a place on the map, so they turn with you by themselves. Of the ones that drive, most
  stay on the road you left (your course changing by more than 35 degrees within some 45 m; bends of a whole road don't count).
- **It comes back after a long silence** (40 s; 60 to 75 s for Bluetooth and the phone's WiFi). Half of the guesses start
  afresh, the other half remembers, and the readings decide. So one you passed and come back to is ahead again at once.
- **You stop.** What stays with you stands still when you do.

`detect/Direction.kt` runs them: which hits are followed (24 at once, remembered for ten minutes), the readings of each second
(every frame straight from the USB adapter's driver; the phone's own WiFi and Bluetooth as they come), and your position,
speed and course from GPS, once a second all the time you drive. A gap in GPS (a tunnel) is bridged.

The word is the likeliest of the three. Each second counts half against the ones before it, and another answer takes over
when it is 16 points likelier, so it doesn't flicker. The number is the tracker's own, except for "with you" on the adapter,
which it is too quick with: there it also takes how far you drove since it was first heard and since it was loudest.

## What the drives showed

From ten drives in December 2026 (about 735 miles, a million readings) and 39 lock-on sessions.

- **What you hear first is ahead.** Of 13,486 first hearings at speed of transmitters whose place was known from other
  drives, 82-84 % were ahead and 13-16 % behind.
- **The level alone says nothing about the side.** At equal distance ahead and behind differ by under 1 dB in the logs, and
  by 4-6 dB for the adapter on the dash. The state has to come from the movement.
- **Weak levels flatten out.** Around -82 to -86 dBm on 5 GHz the reported level barely changes for hundreds of metres; the
  model has the receiver's floor in it, or everything far away would look like it moves with you.

**Is a 75 right three times in four?** The number against the truth, up to a minute after the hit was last heard:

| Shown | 55 | 65 | 75 | 84 | 93 | 99 |
|---|---|---|---|---|---|---|
| 1,500 real passes of fixed WiFi at speed (place known from other drives): right | 51 % | 65 % | 78 % | 89 % | 95 % | 99 % |
| Mix of real passes, real ride-alongs and simulated encounters: right | 53 % | 62 % | 72 % | 82 % | 89 % | 97 % |
| "With you" alone, in that mix: right | 50 % | 63 % | 71 % | 83 % | 92 % | 95 % |

| Test | Result |
|---|---|
| Real passes of fixed WiFi | the word changes once (median; 3 at most in 90 %); "Behind you" 2 s after the pass (median); "with you" at 80 or more wrongly in 1 % |
| Real lock-ons with a clear pass | right in every second of the 12 s before; "Behind you" within 3 s of the loudest second in 8 of 9 (the other: 9 s) |
| 410 real devices that rode along for a mile or more | "with you" in 82 %, after 1.4 km (median); at 80 or more in 61 %, after 2 km. These readings came 3 s apart |
| The one hit in the logs that stayed with the car (an Axon car, 2.4 km) | "Behind you" 1 s after it was loudest, "With you" 12 s after, and it stayed so for the two minutes left |
| All 590 real police-type hits | shown from the first second when driving; never blank once shown |
| Simulated follower | "with you" after about half a kilometre with a lock-on, at 80 or more after 0.8 km |

Bluetooth was checked in simulation only: body gear was heard too rarely on the drives.

## Limits

- It needs GPS and a moving car. Standing still from the start there is no direction, only closer / farther.
- A car that overtakes you is the hard one. One antenna hears the same as when you overtake it: in the simulation the side was
  right only 4 times in 10, and once it is out of range it mostly reads "Behind you". Front and rear antennas (below) can
  tell the two apart.
- One that keeps its distance and never went past has no "ahead" or "behind" to show, only "moving with you".
- A loud transmitter far off and one moving with you sound alike for the first half mile or so.
- Bluetooth is worn as well as built into cars: it is only followed from 15 mph, and never as a place or distance. Slower than
  that its signal isn't used at all; the direction from before stays and only follows your own movement, for three minutes.
- Your own watchlist entries and trackers get no direction.

## Front and rear antennas

Settings › USB WiFi › antennas point front and rear is for an adapter whose first antenna (path A) points ahead and the
second (path B) back. The driver reports each path's level for every 5 GHz frame, and their difference then says ahead or
behind directly, also for a car that keeps its distance. Leave it off for a normal adapter. Tested in simulation only.

## Log

One line a second per hit that is being heard, in the USB WiFi log, and one when a silent one changes; no address:

    direction: Sierra Wireless AirLink (USB): ahead 88 | ahead 0.88 behind 0.07 with 0.09 | -74 dBm x8 | 27 m/s, 312 m since first heard
