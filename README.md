# Iris 2

Text messages and GPS beacons over any voice radio, for Android 5 to 16.

This is version **2.0.9**. New since 2.0.8: the keyboard closes after *Send*, the chat follows new messages, a hint about the speaker's volume, and a channel test that counts every chirp, sends weaker ones and explains clipping. New since 2.0.7: a channel test for experts. New since 2.0.6: words are no longer cut off on phones whose speaker leaks. New since 2.0.5: a new way of keeping the speaker from hearing itself (the ticking after a transmission), a talk button that is green until the voice goes out, repeats once a minute and *Send now* at any time. New since 2.0.4: Android's volume warning appears when Iris is opened instead of during a transmission. New since 2.0.3: the opening tone is no longer sent again and again while talking, *Send now* for the voice message, and no boosting of hum and clicks in the pauses. New since 2.0.2: a Voice tab for talking over the radio and for repeating a voice message. New since 2.0.1: the sound on the phone's speaker is evened out, so that it is equally loud on phones that record the cable weakly. New since 2.0.0: the radio can be heard through the phone's speaker, and Iris asks at the start whether people also talk on the channel.

Iris 2 is a rewrite of Iris 1.1.2 in plain Java with no third-party libraries. It installs next to Iris 1. **The two cannot talk to each other**, because the waveform is new.

## Getting an APK

**Without installing anything:** push this folder to a GitHub repository. The *Build APK* workflow runs by itself; open the run under *Actions* and download `iris-apk`.

**On your PC:** open the folder in Android Studio and press Run, or with an Android SDK installed run `gradlew :app:assembleRelease`. The APK appears in `app/build/outputs/apk/release/`, or in `apk/debug/` after Run or Build APK in Android Studio, and has the version in its name.

All builds are signed with `app/debug.keystore`, so updates install over each other. Use a private key before publishing in a store.

## First use

1. Choose a callsign, allow the permissions, and allow unrestricted battery use (Settings, Reliability).
2. Radio: same frequency everywhere, VOX on and sensitive, squelch low but not open.
3. Leave the radio link on **Medium**. Stations with different presets still understand each other.
4. Settings, Statistics shows the audio level and says whether the volume is right.

## Hearing the radio

Settings, *Hear the radio* plays the received audio through the phone's own speaker while the cable stays plugged in and Iris keeps decoding:

- **Off**: silent. This is what *Data only* chooses when Iris starts.
- **Iris packets only**: each packet from its beginning, voice stays silent.
- **Everything**: voice and packets. This is what *Data and voice* chooses.

*Remember my choice* stops the question. It can be turned on again under Radio link details, *Ask about voice at every start*. Choosing *Iris packets only* turns the question off, because its answers would undo it.

Voice comes a little under a second late. Packets are played when they are complete. On some phones the speaker leaks back into the cable input; Iris then pauses the speaker briefly when it suspects an echo, to tell it from a real voice, and lowers the loudness if needed. The speaker is off while Iris sends. It needs Android 6. Iris plays only silence until Android confirms that the sound goes to the speaker, because through the cable it would key the radio. If a phone refuses, the setting says so. The level is evened out automatically; *Speaker loudness* under Radio link details makes it louder still.

## Voice

The *Voice* tab sends your voice from the phone's own microphone through the cable. **Use it sparingly**: it takes up far more of the channel than data.

- Hold the button to talk, up to one minute per press. The opening tone keys the VOX first; speak when the button turns red. If a packet is coming in, Iris waits until it is complete.
- *Repeat over and over* sends a message at a fixed interval, at least one minute from start to start. Record it (up to 20 seconds) or choose an audio file; longer files are cut to 20 seconds. *Send now* sends it at once, as often as you like. Repeats wait for a clear channel, at most half a minute, go on with the screen off, and end when they or the radio service are turned off.
- Many phones can only listen to one microphone at a time, so Iris cannot receive while you talk or record.
- Without a cable Iris does not send voice, because the phone would hear itself.

### Android's volume warning

Android warns about loud headphones and holds the volume down until someone taps OK. Iris asks for the full volume as soon as it is opened with the cable in, so that the warning comes then and not while sending. If the limit returns while Iris is in the background, transmissions go on more quietly, without the warning, and a notification asks you to open Iris.

## Channel test

Settings, For experts, *Channel test* measures which tones a pair of radios lets through. One phone listens, the other one sends two slow sweeps from 150 to 5000 Hz. The listening phone plots the received level and the noise for every frequency, names the 3 dB and 10 dB points, and says whether another place for the signal of Iris would be better. It changes no setting. The numbers can be shared as text.

| Preset | Data rate | 30 character text on air | Opening tone | Tries | Relays |
|---|---|---|---|---|---|
| Slow | about 500 bit/s | about 2.6 s | 1.0 s | 4 | 2 |
| Medium | about 1000 bit/s | about 1.7 s | 0.75 s | 4 | 1 |
| Fast | about 2000 bit/s | about 1.2 s | 0.5 s | 3 | 1 |

A fourth speed, Turbo (about 3800 bit/s), is under Radio link details.

## What the simulations showed

![Results](docs/link_results.png)

The simulator (`sim/`) modulates real FM with 2.5 kHz deviation: microphone filter, pre-emphasis, limiter, fading, noise, discriminator, squelch and VOX delay, and up to 80 ppm of sound card error. Iris 1 is the original Python code, unmodified, on the same channel. The figures below are simulated. In a field test with two UV-82HP on high power, stock antennas and close to the ground, Fast was still good at 1.36 miles, Slow at 3.5 miles, and the last packets got through at 4.15 miles.

Signal needed for 90% of 60 byte messages on the first try, read off the simulated points:

| | Iris 1 | Fast | Medium | Slow |
|---|---|---|---|---|
| Standing still | 8 dB | 4 dB | 2 dB | 1 dB |
| Walking | 22 dB | 10 dB | 10 dB | 6 dB |
| Driving | 22 dB | 8 dB | 6 dB | 4 dB |

Failure rates of the error correction schemes at identical air time (full table in `docs/results/fec.txt`):

| Case | RS only | RS + convolutional (WiMAX) | Turbo (LTE) | Turbo + RS |
|---|---|---|---|---|
| 60 bytes, driving, 5 dB | 96% | 33% | **9%** | 23% |
| 200 bytes, driving, 4 dB | 100% | 88% | **25%** | 34% |
| 60 bytes, still, 2 dB | 100% | 51% | **1%** | 20% |

- **Reed-Solomon was dropped.** Its parity takes air time that the turbo code uses better, and the turbo code showed no error floor that RS could repair. To try it anyway, set `rsParity` in `Mode.java`.
- **FM noise comes as clicks.** The decoder assumes heavy-tailed instead of gaussian noise, which cut the losses several times over in fast fading.
- **16-QAM with a strong code beats QPSK with a weak one** at the same speed, even through an overdriven microphone input.
- **Repeats are added up.** With Fast at 3 dB while driving, four tries deliver 84%; without combining it would be 0.3%.
- Below about 1 dB the FM receiver itself gives up, and no code can help.

## How it works

| Folder | Content |
|---|---|
| `core/` | Modem, error correction, mesh, map tiles, storage. No Android code. |
| `app/` | Service, audio, location, OsmAnd, screens |
| `sim/` | Radio simulator, self test, runner for the Iris 1 code |

- **Waveform:** 64 carriers from 500 to 2470 Hz, DFT-spread like an LTE uplink, 36 ms symbols. The 20 byte header always uses the strongest coding. Slow repeats it at the end, and the receiver works backwards through the stored audio.
- **Coding:** CRC-24, LTE turbo code (8 states, QPP interleaver, circular buffer with 4 redundancy versions), then an interleaver across the whole frame in time and frequency.
- **Sizes:** a position is 12 bytes (Iris 1: about 65). Text is compressed with a shared dictionary. The limit is 300 bytes after compression.
- **Mesh:** every station relays a frame at most once, acknowledgements go first, and overheard acknowledgements cancel pointless relays.

## Commands

    gradlew :sim:selfTest
    gradlew :sim:link --args="200 MEDIUM 60 2 1 0.3 4 8 12"
    gradlew :sim:fec  --args="300 60 12 2 25 4 5 7"

`link`: trials, mode, bytes, Doppler in Hz, microphone overdrive, volume, then signal levels in dB.

## Map servers

OpenStreetMap forbids downloading areas in advance, so *Save an area* works with the USGS maps (public domain, USA) and with your own server. Tiles you look at are kept from every server. Sentinel-2 images are for non-commercial use.

Own server: `http://host:8080/styles/basic/{z}/{x}/{y}.png` (tileserver-gl) or `http://host:8000/services/name/tiles/{z}/{x}/{y}.png` (mbtileserver).
