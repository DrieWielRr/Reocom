# Reocom guide

Everything about installing, setting up and using Reocom. For a short overview see the
[README](../README.md); for how it is built and why, the [design notes](DESIGN.md).

- [How it fits together](#how-it-fits-together)
- [Before you start](#before-you-start)
- [1. Install the integration](#1-install-the-integration)
- [2. Add your doorbell](#2-add-your-doorbell)
- [3. Install the app and pair it](#3-install-the-app-and-pair-it)
- [4. Choose how a ring reaches your phone](#4-choose-how-a-ring-reaches-your-phone)
- [Using the app](#using-the-app)
- [Using the app without Home Assistant](#using-the-app-without-home-assistant)
- [Quick options](#quick-options)
- [Several phones, and "answered"](#several-phones-and-answered)
- [History and Frigate](#history-and-frigate)
- [Doorbell and chime in Home Assistant](#doorbell-and-chime-in-home-assistant)
- [Events and services](#events-and-services)
- [App settings](#app-settings)
- [Updates](#updates)
- [Security and privacy](#security-and-privacy)
- [Troubleshooting](#troubleshooting)
- [Building from source](#building-from-source)

## How it fits together

```
Doorbell ──webhook──► Reocom integration ──Companion app──► Your phone
                            ▲                                   │
                            └── answered, quick options ────────┤
                                                                ▼
                                          Doorbell ◄──video, sound, talk── Reocom app
```

1. Someone presses the doorbell. The doorbell calls a webhook address the integration made for it.
2. The integration takes a snapshot and sends each chosen phone an encrypted package with the doorbell's
   details, through the Home Assistant Companion app.
3. The phone rings. When you answer, the app connects to the doorbell directly for video, sound and
   talk. Everything else (shortcuts, "answered") goes through Home Assistant.

Only the doorbell's **Visitor** event (the button) rings. Motion and person detection never ring; they
only switch sensors in Home Assistant.

## Before you start

- **Home Assistant** (a recent release; Reocom is developed against 2026.10) with the **Companion
  app** installed and signed in on the Android phone. The Companion app is what delivers the ring.
- **A Reolink video doorbell** on your network. It has to be able to reach Home Assistant (it pushes
  the ring to it) and your phone has to be able to reach the doorbell and Home Assistant.
- **Two users on the doorbell** are worth having:
  - an **administrator**, for the integration. Playing the doorbell's recorded replies and changing its
    volumes is refused for a normal user.
  - a **normal user**, for the phones. Its details are sent (encrypted) to your phones, so a lost
    phone never holds an administrator password. Live video and two-way talk work with a normal user.

  You can start with one user. If you leave the "app user" empty during setup, the main user is sent
  to the phones, and Home Assistant shows a warning under *Settings, Repairs* for as long as that user
  is an administrator. You can give the phones a normal user later under **Configure, Phone login**
  (leave it empty to go back to the setup's user).
- **Android 8.0 or newer** on the phone.
- **Away from home:** Reolink's own protocols are not encrypted, so use a VPN to reach the doorbell and
  Home Assistant from outside. Reocom does not open anything to the internet.

## 1. Install the integration

**With HACS** (recommended). The quick way is this button, which opens HACS on Reocom in your own Home
Assistant (you give it the address of your instance the first time):

[![Open your Home Assistant instance and show the repository inside HACS.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=DrieWielRr&repository=Reocom&category=integration)

Or by hand:

1. In HACS, open the menu, choose *Custom repositories*, add `https://github.com/DrieWielRr/Reocom`
   as category *Integration*.
2. Find **Reocom** in HACS, download it and restart Home Assistant.

**By hand:** copy the `custom_components/reocom` folder of this repository into the
`custom_components` folder of your Home Assistant configuration, and restart Home Assistant.

Once a doorbell is added, the integration shows up like this under *Settings, Devices & services*,
with the doorbell and its chime as devices:

![The Reocom integration in Home Assistant](screenshots/ha-integration.png)

## 2. Add your doorbell

In Home Assistant go to *Settings, Devices & services, Add integration* and choose **Reocom**. Setup
has two steps.

<img src="screenshots/ha-add.png" alt="The form for adding a doorbell" width="380" align="right">

**The form.** Give the doorbell a name, its address (and port, 80 by default) and the user and
password of the doorbell's administrator. Optionally fill in the **app user**: a normal user on the
doorbell that is sent to the phones instead.

**Step 1 of 2: tell the doorbell.** The integration shows a webhook address. In the doorbell's push
settings (in the Reolink app or the doorbell's web page) set that address as the webhook, then press
the doorbell's *test* button. The doorbell may report an error; ignore it. The page continues by
itself when the test message arrives.

**Step 2 of 2: check the button.** Make sure the **Visitor** event is switched on for the webhook and
that the push schedule is on, then press the doorbell once. Nobody is notified during setup. The page
continues when the press arrives. (If it does not arrive you can continue anyway and check later;
until it works nobody is notified when someone rings.)

**Choose the phones** that ring. Phones are listed when they have the Companion app. You can change
this later.

> Without an administrator user the integration still reports visits and notifies your phones, but the
> volumes and recorded replies are not offered. Setup tells you so.

## 3. Install the app and pair it

1. Download the APK from the [latest release](https://github.com/DrieWielRr/Reocom/releases/latest)
   and install it. Android asks you to allow installing from this source once.
2. In Home Assistant open the doorbell's **Configure** and choose **Pair a phone**. Pick the phone.
   Home Assistant shows a QR code. (Pairing makes a new key, so a phone that was paired before has to be
   paired again.)
3. In the app open *Settings* (the gear on the main screen), choose **Pair this phone** and scan the
   code. If scanning is not possible, copy the code text from Home Assistant and paste it in the app.
4. When the app says it is paired, press **Submit** in Home Assistant.

The phone is paired but does not know your doorbells yet. Home Assistant offers to send them:

- **Open the app on the phone now** launches the app with the doorbell. The first time this needs the
  Companion app to have the *Display over other apps* permission (see below).
- **Send a notification instead**: tap it on the phone and the doorbells are added.
- **Not now.** The doorbells then arrive with the first ring.

You can also use the `reocom.send_doorbells` service at any time.

<img src="screenshots/ha-pair.png" alt="Choosing the phone to pair" width="380">

## 4. Choose how a ring reaches your phone

In the doorbell's **Configure** (the gear next to the doorbell in the integration page) there are four
entries: *Phones and settings*, *Phone login*, *Quick options*, *Pair a phone* and *Send a test ring*.

<img src="screenshots/ha-menu.png" alt="The Configure menu" width="380">

Under **Phones and settings** you choose the phones and how a ring reaches them (the same form holds the
Frigate and Answered sensor fields described further on):

<img src="screenshots/ha-settings.png" alt="Phones and settings" width="380">

| Mode | What happens |
|---|---|
| **Notification** (default) | A notification with the snapshot and an *Answer* button. Tapping it opens the app on the ring screen. |
| **Open the app straight away** | The Companion app launches Reocom directly on the ring screen, no tap needed. |
| **Both** | The app opens and a notification is sent too. |

*Open the app straight away* uses the Companion app's `command_activity`, which Android only allows
with **Display over other apps** switched on for the *Home Assistant* app (Android settings, Apps, Home
Assistant, Display over other apps). Only you can allow that on the phone. Without it the app does not open, so keep *Notification* or *Both* until it works. Use **Send a test ring** in the same
menu to try it.

A ring older than 90 seconds is not played: tapping an old notification just opens the call.

## Using the app

### The ring screen

![The ring screen](screenshots/ring.png)

The logo shakes and the phone rings and vibrates, over a small live picture of the door.

- **Slide to answer.** Drag the green button to the right.
- **Deny.** Touch the red button; it unfolds a track upward. Drag the X to the top to deny. The extra
  gesture keeps a pocket from denying a visitor. The back button also denies.
- **Quick options.** One button opens a card with your shortcuts (below). Opening it silences the ring.
- If nobody answers, the ring stops after the *ring duration* and you get a **missed ring**
  notification with the picture.

While it rings the camera's sound and the microphone stay off. A phone turns its ring down when a call
audio stream starts, so they only start once you answer.

### The call screen

![The call screen](screenshots/call.png)

- The top shows how long you have been connected, the **signal bars** (the round trip to the doorbell,
  colour graded) and the **microphone state** (grey while connecting, green when ready).
- **Hold to talk.** While you hold, your voice goes to the doorbell and the door's sound is turned down
  so the phone's speaker is not heard again by its microphone (echo).
- **Lock the microphone on:** slide up while holding (the button follows your finger and locks with a
  buzz), or press twice quickly. Press the button once to end it.
- The speaker button at the left switches the sound between the loudspeaker and the earpiece.
- The X closes the call and its sound at once; the back button does the same.
- Your **quick options** are the row above the talk button.

If the doorbell still holds the last talk session (after an app was killed) it refuses a new one for a
little while. The app tries again by itself and says so; tapping the microphone icon tries at once.

## Using the app without Home Assistant

You do not need Home Assistant to use the call screen. In the app open *Settings* (the gear), choose
**Add a camera** and fill in:

- a **name**,
- the camera's **address** (for example `192.168.1.20`),
- the **port** (9000 is the one the Reolink protocol uses, and the default),
- the **user** and **password** of a user on the camera. A normal (non-administrator) user is enough.

The app opens the live video and two-way talk straight away, and the next time you open the app it
shows that camera again. Cameras added by hand are listed under *Settings, Doorbells*, with a bin to remove
them, next to the ones that came from Home Assistant.

What you do not get, because it comes from Home Assistant: the ring screen and the sound, notifications,
quick options, the history of rings and the Frigate link. You start the call yourself by opening the app. The
address and login are kept on the phone, sealed with a key of its own that Android keeps (and nothing else
sees). *Forget all doorbells and pairings* removes them too.

If you remove the camera that is in use (the bin in *Settings*), the call screen leaves it at once. With one
camera left it opens that one; with several it shows a list to pick from, with *Add a camera* below it.

## Quick options

Up to three shortcuts on the ring and call screens, edited in the doorbell's **Configure** under
**Quick options**.

| Field | |
|---|---|
| **Name, icon** | Shown on the button. Icons: gate, light, lock, door, reply, bell, power, garage. |
| **What it does** | *Action*: any Home Assistant action (open a cover, unlock, switch a light, run a script). *Reply*: play one of the doorbell's recorded messages (needs the administrator user). |
| **Hold to confirm** | Needs a long press. Use it for anything that opens something. |

The app only tells Home Assistant "option 2 was pressed". What it does is kept in Home Assistant, so a
phone can never run something you did not set up. A quick option works from the ring screen too, and
pressing one while it rings silences the ring and writes the ring down as answered.

A recorded reply plays on the doorbell's speaker, which the doorbell only does while no talk channel is
open. The app lets go of its own talk channel when you press a reply and opens it again after about nine
seconds.

The editor in Home Assistant, and the result on the phone:

<img src="screenshots/ha-quick.png" alt="The list of quick options" width="300"> <img src="screenshots/ha-quick-edit.png" alt="Editing a quick option" width="300">

![The quick options](screenshots/quick-options.png)

## Several phones, and "answered"

When more than one phone rings, the first to answer wins: the others stop ringing and write the ring
down as **answered**. Each ring has an id; ringing phones ask Home Assistant every couple of seconds
whether it was answered, so this works in every ring mode.

You can also pick an **Answered sensor** under *Phones and settings*: a binary sensor (a door contact,
for example), an `input_boolean` or a switch. When it turns on during a ring, every phone stops ringing
and marks the ring as answered. A sensor that turns on when nobody is ringing does nothing.

## History and Frigate

![The ring history](screenshots/history.png)

*Settings, Recent rings* keeps the last ten rings on the phone: when, which doorbell, what happened
(answered, denied, missed) and a frame from the camera. Nothing leaves the phone.

For a link to the recording in [Frigate](https://frigate.video), fill in two fields under *Phones and
settings*: the **Frigate address** (for example `http://frigate.local:5000`; `http://` is added if you
leave it out, and add the port if Frigate does not answer on the default one) and the **camera name in
Frigate**. Each ring after that shows **View recording** on its history row. It opens the clip from ten
seconds before the ring to fifty seconds after it. Frigate has to be reachable from the phone, and
older rows and rings from before you set the fields have no link.

## Doorbell and chime in Home Assistant

The integration creates these (the ones marked * need the administrator user):

- A **Visitor** binary sensor, on for ten seconds after the doorbell button. Sensors for the other
  events the doorbell reports (motion, person, vehicle and so on) are created the first time each one
  arrives.
- Volumes*: *Volume*, *Speak volume* and *Doorbell volume*, as far as your doorbell has them.
- **Reply***: a select that plays a recorded reply when you choose it.
- Each **chime** paired with the doorbell is its own device with: *Chime volume* (0 to 4), *Chime
  light*, *Silence chime for* (minutes, up to 12 hours, 0 ends the silence), a tone select for every
  kind of event (*Visitor tone*, *Motion tone* and so on, including off) and *Play tone*, which plays
  a melody on the chime. A chime that is out of reach shows as unavailable.
- Deleting the doorbell removes what it remembers of its last ring.

![The doorbell device](screenshots/ha-doorbell.png)

![The chime device](screenshots/ha-chime.png)

The snapshot of the last ring is kept in memory, one picture per doorbell, replaced by the next ring. The
notification shows it from `/api/reocom/snapshot/<doorbell id>`, an address that needs a login to Home
Assistant (the Companion app sends its own). Nothing is written to the `www` folder, whose files anyone who can
reach Home Assistant can fetch without logging in. (Version 1.0.0 did write `www/reocom/<id>.jpg`; the
newer version removes that file by itself.)

## Events and services

Events, for your own automations:

| Event | When | Data |
|---|---|---|
| `reocom_ring` | the doorbell rang | `doorbell`, `name`, `kind` |
| `reocom_answered` | the ring was answered | `doorbell`, `name`, `by` (a phone, or `sensor`) |
| `reocom_button` | a quick option was pressed | `doorbell`, `button`, `label` |

Services:

- `reocom.test_ring`: ring the chosen phones as if the doorbell was pressed. Optional `doorbell`.
- `reocom.send_doorbells`: send the doorbells to a phone (optional `phone`, the notify service name; by
  default all paired phones). `open_app: true` opens the app directly instead of sending a notification.

## App settings

Open them with the gear on the main screen.

- **Doorbells**: the doorbells this phone knows, with a bin to forget one.
- **Pair this phone**, **Recent rings**.
- **Talking, Echo cancellation**: the phone's echo canceller on the microphone. It is off by default.
  Some phones turn your voice down along with the door's sound, so you are hard to hear at the door;
  turn it on only if the person at the door hears an echo of their own voice. Takes effect at the next call.
- **Ring sound and vibration**: pick one of ten chimes and ringtones (tap to hear it), the volume, how many
  times the sound repeats (1 to 10, or until the ring ends; the vibration carries on for the whole
  ring), the **ring duration** (10 to 120 seconds, 40 by default), a vibration pattern, and two
  checkboxes, both off by default: **ring on silent** (the ring uses the alarm stream, with a temporary
  volume that is put back afterwards) and **ring in Do Not Disturb**. *Test the ring* tries all of it.
- **About**: version, author, a link to this repository and the update check.
- **Forget everything**: removes every doorbell and key from the phone.

![Settings](screenshots/settings.png)

## Updates

The app can check this repository's releases by itself, at most once a day (switch it off in *About*).
When there is a newer release it offers to download it and hands it to Android's installer. It only
downloads from this project's own release address, and Android only accepts an update signed with the same key
as the installed app, so an update can never come from anyone else. The integration is updated through
HACS.

## Security and privacy

- **Pairing** makes a random 256-bit key, held by the integration and by the phone (in the Android
  Keystore). Both directions use AES-256-GCM with it.
- **Home Assistant to phone:** the notification carries a title, the snapshot (from an address that needs
  a login) and one encrypted package with the doorbell's address and login, the quick options (how to draw them, never what they
  do), the ring's id and the Frigate address. Nothing readable about the doorbell is in the notification
  itself.
- **Phone to Home Assistant:** a message ("option 2 was pressed", "I answered", "was it answered?") is
  encrypted with the same key and carries the time and a random id. The integration refuses what it
  cannot decrypt, what is older than two minutes and what it has seen before. The webhook addresses
  accept calls from the local network only.
- **Passwords** live in Home Assistant's config entry, like any integration's. Use a normal user as the
  *app user* (Home Assistant warns while the phones get an administrator login) so phones never hold an
  administrator password.
- **Network.** Reocom is made for a doorbell and a Home Assistant that are on your own network, reached from
  outside through a VPN. Do not expose the doorbell or Home Assistant's `/api/webhook` addresses to the internet.
  The doorbell is reached over plain HTTP by default; if you point the integration at an HTTPS port, the
  certificate is not verified, because these doorbells use self-signed ones (Home Assistant's own Reolink
  integration does the same). The app talks to the doorbell with Reolink's own protocol, which is not encrypted.
- **Quick options on the lock screen.** The ring screen is shown over the lock screen, and its quick options
  work there on purpose: the screen only appears when someone rang the doorbell, and what a quick option
  does is entirely your choice in Home Assistant. If an action is too sensitive for that, leave it out of
  the quick options, or make it a *hold to confirm* one.
- The history, pictures and keys stay on the phone. Reocom has no server and sends nothing anywhere but
  to your Home Assistant, your doorbell and (for updates) GitHub.

## Troubleshooting

**Setup never hears the doorbell.** Check the webhook address in the doorbell's push settings, that the
doorbell can reach Home Assistant (same network or routed), and that the push schedule is on.

**The test works but pressing the doorbell does nothing.** The **Visitor** event must be switched on for
the webhook, and a phone must be chosen under *Phones and settings*, or nobody rings.

**The phone does not ring in *Open the app straight away* mode.** The Home Assistant Companion app needs
*Display over other apps*. Try *Both*, or a plain notification, to see whether the rest works.

**No sound when it rings on silent.** Tick *ring on silent* (and *ring in Do Not Disturb* if needed)
under *Ring sound and vibration*. Both are off by default.

**"Camera not reachable".** The phone cannot reach the doorbell on its address. Check Wi-Fi or the VPN.

**"The doorbell refuses the two-way channel".** The doorbell still holds the last talk session. The app
retries every few seconds; it clears by itself within a short while.

**You are hard to hear at the door.** Leave *Echo cancellation* off (the default). The app uses the phone's
plain microphone for this reason.

**A quick option fails with a 500.** Look in Home Assistant's log for the line from
`custom_components.reocom.app_channel`. For a recorded reply the user must be an administrator on the
doorbell. If the line is about the camera, update the app and the integration so both know that a
reply needs the talk channel to be let go.

**No "View recording" link.** Both Frigate fields must be filled in, and only rings after that have it.
Add the port to the address if needed.

**The ring plays but the other phone keeps ringing.** The phones ask Home Assistant every two seconds.
Check that the phone can reach Home Assistant, and that the app and the integration are both 1.0 or newer.

**Updating over a copy built from source fails.** Android refuses an update signed with a different key.
Uninstall the app first (pairing has to be redone).

For anything else, turn on debug logging for `custom_components.reocom` in Home Assistant, which logs what
the doorbell sends, and open an issue with the relevant lines (without passwords).

## Building from source

**Integration tests.** `pip install -r requirements-dev.txt`, then `pytest`. Home Assistant needs a current
Python (3.14 at the time of writing).

**App.** In `android/`, with a JDK 17 and the Android SDK (platform 35): create `local.properties` with
`sdk.dir=/path/to/sdk`, then `./gradlew assembleDebug` for a debug build and `./gradlew testDebugUnitTest`
for the unit tests.

**A signed release.** Create your own key with `keytool`, and a file `android/signing/signing.properties`:

```
storeFile=signing/your-key.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`./gradlew assembleRelease` then signs the APK with it. Keep the key safe and out of the repository: an
update only installs over an app signed with the same key.
