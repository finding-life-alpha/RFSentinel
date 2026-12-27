# Ahead, behind or moving with you

Every police-type hit (in-car WiFi, vehicle routers such as AirLink and Cradlepoint, Axon Bluetooth, plate cameras) gets a
state while you drive:

| State | Meaning |
|---|---|
| ▲ Ahead | it is in front of you, parked or coming the other way |
| ▼ Behind you | you passed it |
| ◆ Moving with you | it goes your way at about your speed; "ahead" or "behind" is added when it went past first |

"Likely" (a `?` in the list) means it leans that way but isn't sure. It shows on the live read card, as a box on list rows,
as the dot's place on the radar (top is ahead), on the device page and on the car screens, and is spoken once when clear if
voice alerts are on. Settings › USB WiFi › Police hits: ahead, behind or with you.

## How it works

One antenna can't hear direction. Movement gives it away: something parked or oncoming gets stronger as you close on it and
fades once you passed, at the pace your own speed sets; something travelling with you hardly changes over a distance no
parked transmitter could be heard for.

`detect/AheadBehind.kt` follows one hit with 4,000 guesses at once (a particle filter): a place, a speed and a loudness each,
in four kinds (parked, oncoming, going your way at its own speed, staying with you). Every second each guess moves on, is
asked how strong it would sound where you are now, and gains or loses weight by how well that fits the reading. The weight
ahead, behind and with you is the answer. Each kind and side is redrawn separately, so a less likely story isn't lost by
chance.

`detect/Direction.kt` runs them: which hits are followed, the readings of each second (every frame straight from the USB
adapter's driver; the phone's own WiFi and Bluetooth as they come), your position, and when a state shows (it appears at 72 %
and goes under 60 %; "moving with you" also has to hold for 4 s and 200 m past the loudest point).

While a hit is followed, GPS runs once a second.

## What the drives showed

From ten drives in December 2026 (about 735 miles, a million readings) and 39 lock-on sessions.

- **What you hear first is ahead.** Of 13,486 first hearings at speed of transmitters whose place was known from other
  drives, 82-84 % were ahead and 13-16 % behind.
- **The level alone says nothing about the side.** At equal distance ahead and behind differ by under 1 dB in the logs, and
  by 4-6 dB for the adapter on the dash. The state has to come from the movement.
- **Weak levels flatten out.** Around -82 to -86 dBm on 5 GHz the reported level barely changes for hundreds of metres; the
  model has the receiver's floor in it, or everything far away would look like it moves with you.

How often it is right:

| Test | Result |
|---|---|
| 11 real lock-ons with a clear pass | leaned the right way in 98 % of the seconds of the 12 s before the pass and 99 % of the 12 s after; behind within 2 s of the pass in 10 of 11 (the other: 7 s) |
| 1,500 real passes of fixed WiFi, place known from other drives | a plain Ahead / Behind right 92-96 %, a "likely" one 82-83 %; "moving with you" wrongly in 0.5 % of passes |
| 410 real devices that rode along for a mile or more | recognised in 82 %, after 1.4 km (median); these readings came 3 s apart |
| The one hit in the logs that stayed with the car (an Axon car, 2.4 km) | "Behind you" 1 s after it went past, "Moving with you" 17 s after |
| Simulated follower, lock-on readings | "Moving with you" after about 20 s |

## Limits

- It needs GPS and a moving car. Standing still, only closer / farther.
- A car overtaking you sounds like something you are closing on: it can read as ahead until it is past (about 3 times in 10
  in the simulation).
- One that keeps its distance and never went past has no "ahead" or "behind" to show, only "moving with you".
- A loud transmitter far off and one moving with you sound alike for the first half mile or so.
- Bluetooth is worn as well as built into cars: it is only followed at 15 mph or more, and never as a place or distance.
- Your own watchlist entries and trackers get no direction.

## Front and rear antennas

Settings › USB WiFi › antennas point front and rear is for an adapter whose first antenna (path A) points ahead and the
second (path B) back. The driver reports each path's level for every 5 GHz frame, and their difference then says ahead or
behind directly, also for a car that keeps its distance. Leave it off for a normal adapter. Tested in simulation only.

## Log

One line a second per followed hit in the USB WiFi log, no address:

    direction: Sierra Wireless AirLink (USB): ahead | ahead 0.88 behind 0.07 with 0.09 | -74 dBm x8 | 27 m/s, 312 m since first heard
