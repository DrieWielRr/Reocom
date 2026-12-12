# Reocom design

> The reasoning behind Reocom, kept in step with what was built. For how to set it up and use it, see the [guide](GUIDE.md).

## Goal

Someone rings. Within a few seconds of tapping the notification, you are talking to them.

Target: **about 3 seconds from tap to being heard** (an estimate, to be measured in milestone 0).

## Non-goals

- A general camera viewer. No device list, no recordings browser.
- A background service on the phone. The Home Assistant Companion app delivers the notification.
- iPhone support, in the first version.

## Standalone use

The app also has a manual "add camera" option (*Settings, Add a camera*): enter the doorbell's address,
user and password by hand, and use the call screen without Home Assistant. No notifications, pairing,
quick options or ring screen come with it; it is the same live video and two-way talk, opened from the
app itself. This keeps the app useful to people without Home Assistant, and it needs no separate call
screen: a camera added by hand is stored like a paired doorbell's package (the same JSON), sealed with a
key made on the phone instead of one shared with Home Assistant. It is still one doorbell at a time, not a
device list.

## Overview

```
Doorbell ──webhook──► Reocom integration ──notify (Companion)──► Phone
                           ▲      │                               │
                           │      └─ runs your actions            │ tap
                           │                                      ▼
                           └──── answered / reply / button ──── Reocom app ──video, talk──► Doorbell
```

The app talks to the doorbell directly for video and sound. Everything else goes through Home
Assistant.

## What happens on a ring

1. The doorbell calls the webhook the integration made for it. Only `VISITOR` (the button) and
   `TEST` count; motion and person detection never ring.
2. The integration takes a snapshot and builds an encrypted package for the app.
3. Each chosen phone is reached the way the doorbell is set up to: a notification with the snapshot
   and an *Answer* action, the app opened straight onto the ring screen through the Companion app, or
   both. A ring is only played when it is less than 90 seconds old.
4. The app rings (sound on the alarm stream, vibration) over a screen with the live picture. *Answer*
   by sliding, or deny. Video starts at once; the camera's sound and the microphone only start once
   it is answered, because they would make the phone turn the ring down.
5. When one phone answers, or a door sensor turns on, Home Assistant tells the others, which stop
   ringing and write the ring down as answered. A ring nobody answers becomes a missed-ring notification.

## The app

```
┌──────────────────────────┐
│ Front door          0:07 │
│                          │
│        live video        │
│                          │
├──────────────────────────┤
│ ‹ On our way │ Parcel  › │   quick replies, swipe for more
├──────────────────────────┤
│   🔊       ( 🎤 )     ✕  │
│  sound      talk    close│
│      [ Open gate ]       │   your buttons
└──────────────────────────┘
```

- **Talk:** hold to speak. Slide up while holding, or press twice quickly, to lock the microphone
  on; a press ends it. While the microphone is open the door is turned down, against echo.
- **Already answered:** the other phones stop ringing at once.
- **Language:** follows the phone. English and Dutch to begin with; others are a translation file.
- Opening the app without a ring shows the last doorbell.

## The integration

Set up entirely in the UI:

1. Add a doorbell: name, address, user and password. The integration shows its webhook URL to paste
   into the Reolink settings, and confirms when a test call arrives.
2. Choose the phones to notify.
3. Add quick replies and buttons.
4. Pair a phone: scan a QR code with the app.

Passwords live in the config entry, entered in masked fields. Home Assistant does not encrypt that
storage, but they never appear in YAML, templates or traces.

### Buttons

A button is a label and any Home Assistant action. Reocom knows nothing about gates or locks.

| Field | Example |
|---|---|
| Label, icon | "Open gate" |
| Action | any action: `cover.open_cover`, `lock.unlock`, a script |
| State from (optional) | an entity whose state is shown on the button |
| Hold to confirm | on for anything that opens something |

Quick replies work the same way. The default action plays one of the doorbell's recorded messages.

The app only sends "button 2 was pressed". Home Assistant decides what that does, so the app cannot
call anything that was not set up.

### Events

The integration fires events for *ring* (`reocom_ring`), *answered* (`reocom_answered`) and *button*
(`reocom_button`), for your own automations. No automation is needed for the basic behaviour.

## Security

Pairing creates a random 256-bit key, shared by the integration and the phone (in the Android
Keystore). Both directions use AES-256-GCM with it.

**Home Assistant to phone.** The notification carries the title, the snapshot and one encrypted blob:

```json
{
  "v": 1,
  "doorbell": "front_door",
  "name": "Front door",
  "issued": 1700000000,
  "camera": { "host": "…", "user": "…", "password": "…" },
  "webhook": "…",
  "replies": [{ "id": 1, "label": "On our way" }],
  "buttons": [{ "id": 1, "label": "Open gate", "icon": "gate", "hold": true }]
}
```

Every ring carries the current details, so changing a password or a button needs nothing on the
phone. Only a new key means pairing again.

**Phone to Home Assistant.** A button can open a gate, so the webhook URL alone must not be enough.
Messages from the app are encrypted with the same key and carry the time and a random id; the
integration rejects what it cannot decrypt, what is old, and what it has seen before.

**Network.** Webhooks accept local network calls only. Reolink's own protocols are not encrypted, so
keep the doorbell on a trusted network and use a VPN from outside.

## Reused work

From [ks-reolink-doorbell-intercom](https://github.com/patrick11994/ks-reolink-doorbell-intercom)
(Apache-2.0). In a first reading, these have no dependency on Kiosk Satellite:

- `baichuan/` (login, video, talk), `media/`, `talk/`: plain Java.
- `VideoRenderer`, `AudioRenderer`, `MicCapture`: Android APIs only.

Its call screen and plugin class are tied to Kiosk Satellite and are not reused.

## Repository layout

```
android/                      the app
custom_components/reocom/     the integration (HACS expects it here)
hacs.json
docs/
```

HACS only installs from GitHub, so the public release needs a GitHub repository (a mirror is
enough). APKs are published with its releases.

## Milestones

0. **Prove the speed.** A bare app with one hard-coded doorbell: open, show video, talk.
1. **The call screen:** talk modes, sound, translations.
2. **The integration:** add a doorbell, webhook, snapshot, notification.
3. **Pairing and encryption,** quick options, ring screen, history, "answered", chime control.
4. **Public release:** HACS metadata, signed APK, setup guide, screenshots.

Milestones 0 to 4 are done in 1.0. The standalone mode above came with 1.1.

## Doorbell user rights

Measured on a real doorbell: playing a recorded reply is refused for a normal user and works for an
administrator. Changing volumes is assumed to be the same. So the integration, which runs these, needs
an administrator user. The app's own video and talk work with a normal user (measured: live video, two-way talk and the call screen, all with a normal user).
That makes two users worth having: an administrator for the integration, and a normal one whose details
go to the phones in the encrypted package, so a lost phone never holds an administrator password.

## Still open

- What the doorbell does when two phones try to talk at once.
- A full-screen intent for the ring on a locked phone; for now the ring relies on the Companion app
  opening the app, or a notification.
