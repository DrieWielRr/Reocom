# Reocom

Answer your Reolink video doorbell from your Android phone, seconds after it rings.

*Reocom* is short for **Reo**link Inter**com**: your phone becomes the intercom for your Reolink doorbell.

![The ring screen, the quick options, the call screen and the ring history](docs/screenshots/overview.png)

Reocom is two parts in one repository:

- **An Android app** that rings like a phone call and opens straight onto the doorbell: live video,
  two-way talk, and shortcuts for opening the gate, switching a light or playing a recorded reply.
- **A Home Assistant integration** (installed with HACS) that hears the doorbell, rings your phones
  and runs whatever you attach to the shortcuts.

And in Home Assistant, where you set it all up:

![The chime device, the Configure menu and a quick option in Home Assistant](docs/screenshots/ha-overview.png)

## Why

A visitor does not wait. Opening a general camera app, finding the doorbell and connecting takes long
enough that they have often left. Reocom does one thing: from the ring to talking, fast.

## What you get

- **A ring screen** with sound and vibration, slide to answer, and a guarded deny button. The sound
  plays on the alarm stream, so it can ring on silent if you want it to, and it can break through
  Do Not Disturb.
- **Live video and two-way talk.** Hold to talk, or slide up to lock the microphone on.
- **Quick options:** up to three shortcuts on the ring and call screens, set up in Home Assistant:
  any action you like (open the gate, turn on the light) or one of the doorbell's recorded replies.
- **Several phones.** When one phone answers, or a door sensor turns on, the others stop ringing.
- **A history of the last ten rings** with a picture and what happened, and a link to the recording in
  [Frigate](https://frigate.video) if you use it.
- **Control of the doorbell and its chime** in Home Assistant: volumes, the chime's volume, light,
  tones per event, a "silence for" timer, and playing a recorded reply.
- **Private by design.** What the integration sends to a phone, and what the phone sends back, is
  encrypted with a key only the two of them hold.
- **Works without Home Assistant too:** add a camera by hand (address, user, password) and you get the live
  video and two-way talk straight from the app. The ring screen, notifications and quick options need
  Home Assistant.
- English and Dutch.

## Requirements

- Home Assistant with the Companion app on the phone, for rings, notifications and quick options. Without it you
  can still add a camera by hand in the app and use video and talk. Reocom is Android only; there is no iPhone app.
- A Reolink video doorbell, and a user on it for Reocom. An administrator user lets the integration
  play recorded replies and change volumes; a normal user is enough for everything the phone does.
- The phone can reach the doorbell and Home Assistant: at home, or through a VPN.

## Install in short

1. **Integration:** in HACS add this repository as a custom repository (category *Integration*),
   install **Reocom**, restart Home Assistant, then add the **Reocom** integration under *Settings,
   Devices & services* and follow the two steps. The button below does the first part for you:

   [![Open your Home Assistant instance and show the repository inside HACS.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=DrieWielRr&repository=Reocom&category=integration)
2. **App:** download the APK from the [latest release](../../releases/latest) and install it. The app
   can check for newer releases by itself.
3. **Pair:** in the integration's *Configure*, choose *Pair a phone*, then scan the code in the app.

The [guide](docs/GUIDE.md) goes through every step and every setting, and has a troubleshooting
section. How it is built, and why, is in the [design notes](docs/DESIGN.md).

## Status

Version 1.0. Reocom is not on the Play Store; releases are published here.

## License

[Apache-2.0](LICENSE). See [NOTICE](NOTICE) for the work it builds on. Reolink is a trademark of its
owner; Reocom is not affiliated with or endorsed by Reolink.
