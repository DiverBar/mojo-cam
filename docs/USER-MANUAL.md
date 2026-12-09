# Mojo Cam — user manual

For Mojo Cam 0.9.14 (December 2026). Versions up to 0.9.10 were called CamRemote.

Mojo Cam turns an old Android phone into a camera for your home, and lets your other phones watch it, talk through
it and record from it. Everything stays in your home: no accounts, no passwords, no outside servers.

- **The camera phone** is the old phone that stays at home, pointed at what you want to watch.
- **Your phones** (the "owners") watch, listen, talk, record, and decide who else may watch.
- **Guests** are people you invite. They can only watch the live picture, and only until the date you choose.

Contents:
1. [Everyday use](#1-everyday-use)
2. [For guests](#2-for-guests) (a page you can hand to a guest)
3. [One-time setup](#3-one-time-setup)
4. [When something goes wrong](#4-when-something-goes-wrong)
5. [Safety and privacy](#5-safety-and-privacy)

---

## 1. Everyday use

### Watching
1. Open Mojo Cam and tap **Remote (controls a camera)**.
2. The live picture appears near the top. Above it, the camera's status: **Idle** or **RECORDING 0:12:34**, the
   camera phone's battery, and its free space.

On the picture:
- **Pinch** with two fingers to zoom in, **drag** to look around, **double-tap** to see the whole picture again.
- After **30 minutes without a tap**, the picture pauses to rest the camera phone. Tap anywhere to keep watching.

Away from home, the status says **"Watching from away (through home)"**. The picture is a little slower there.

### Talking and sounds
- **Hold to talk:** press and hold the button and speak. Your voice comes out of the camera phone's speaker. Let go to
  stop. (The first time, Mojo Cam asks to use your microphone.)
- **Chime, Whistle, Beep:** one tap plays a short sound on the camera phone — handy to get a pet's attention.
- Only one person can talk at a time. If someone else is talking, you'll see "Someone else is talking".

### Listening
- Switch on **Listen** to hear the camera phone's microphone. While it's on, it reads **Listening** in red.
- Listening stops while you hold to talk (so you don't hear yourself), then starts again.

### Recording and playback
- **Record** starts a recording on the camera phone; **Stop** ends it. The status line shows "RECORDING" and the time.
- **Playback** lists the recordings. Tap one to watch it. **Refresh** updates the list.
- Recordings are saved on the camera phone (inside the phone, or on its SD card — chosen on the camera phone) in
  10-minute pieces. They stay there; nothing is sent anywhere else.
- **Careful:** uninstalling Mojo Cam from the camera phone deletes its recordings.

### Watching for motion
Further down the Remote screen, under **Motion**:
- **Watch for motion when nobody is watching:** the camera phone records by itself when something moves.
  It uses more battery, so keep the camera phone plugged in.
- **Sensitivity:** Low (only big movement), Medium, or High (small movement, even someone standing still).
- **Motion areas:** draw up to 4 boxes on a still picture where movement counts (drag to draw, tap a box to remove it,
  no boxes = the whole picture). Tap **Save**.
- **Motion playback:** the list of times something moved, each opening its recording.
- **Rotate picture:** turns the picture a quarter turn each tap, if the camera phone sits sideways.

The status line may say "Watching for motion", "Motion recording", or "Too dark to watch for motion".

### Alerts from the camera
Your phones check the camera about every 15 minutes, even when Mojo Cam is closed, and warn you when:
- the camera battery is **low (20%)** or **very low (10%)**;
- the camera phone is **unplugged** or **hot**;
- the camera **hasn't answered for 30 minutes**.

For these to work while you're away, Mojo Cam must be allowed to run in the background: if the Remote screen shows
"Camera warnings while you're away need Mojo Cam to run in the background", tap **Allow** and pick
**Unrestricted** (or "Don't optimize").

### Inviting a guest
1. On your phone: **Remote** → scroll down → **Viewers** → **Invite a guest**.
   (The Viewers button appears a few seconds after the Remote screen opens, near the bottom.)
2. Type the guest's name. Choose:
   - **Can listen to sound** — leave it unticked unless they should hear the microphone.
   - **Access ends after** — 1 day, 7 days, 30 days, or Never.
3. Tap **Make invite code**. A code appears on your phone.
4. The guest opens Mojo Cam on their phone, taps **Remote → Scan camera**, and points it at your screen.
   (Hold the phones about a hand's width apart, further for older phones; tap the code on their screen to focus.)
5. The guest's phone says "Joining…" (it can take several seconds), then shows the live picture.

Good to know:
- The code works **once**. After one phone has used it, a photo of it is worthless.
- The code closes after **2 minutes**. An unused invite stops working after **15 minutes**.
- The code screen blocks screenshots, so it can't be sent as a picture. The guest scans it in person.
- **For now, the guest must be on your home Wi-Fi** to join and to watch.

### Removing someone
- **One person:** **Viewers** → **Remove** next to their name → confirm. Their picture and sound stop at once;
  everyone else keeps watching. This works for guests and for owners' phones.
- **All guests at once:** **Viewers** → **Remove all guests**.
- **Everyone** (emergency): on the camera phone, **Camera → Viewers → Remove everyone**. Every phone must scan a new
  code to come back.

You can remove people from the camera phone or from any owner's phone. "This phone" (your own) and "Camera phone"
can't be removed from the list — to stop using a camera on your phone, use **Forget this camera** instead.

The Viewers list shows each phone's name, kind ("Owner", "Guest · ends Fri Dec 4", "Guest · invite not used yet")
and when it last watched.

---

## 2. For guests

*You've been invited to watch someone's home camera. Here's all you need.*

1. **Install Mojo Cam** on your phone (Android 7 or newer). Download `mojo-cam-0.9.14.apk` from the Mojo Cam
   releases page (github.com/DiverBar/mojo-cam/releases) and open it. Your phone will ask whether to allow installing
   apps from your browser: tap **Settings**, turn on **Allow from this source**, go back and tap **Install**. After
   installing, turn **Allow from this source** off again (Settings → Apps → your browser → Install unknown apps).
   Or ask the person who invited you to help.
2. Be **on their home Wi-Fi** (for now, guests can only watch there).
3. Open Mojo Cam, tap **Remote (controls a camera)**, then **Scan camera**.
4. Point your phone at the code on their phone, about a hand's width away. If it won't read, hold it a bit further
   and tap the code on your screen to focus.
5. Wait for "Joining…" to finish. You'll see **"Watching as a guest"** and the live picture.

What you can do:
- Watch the live picture (pinch to zoom, drag to look around, double-tap for the whole picture).
- Listen, if the owner allowed it (you'll see a **Listen** switch).

Your screen shows when your access ends, for example "Guest access · ends Fri Dec 4". After that — or if the owner
removes you — you'll see "Your guest access has ended. Ask the owner for a new invite."

To remove the camera from your phone: scroll down and tap **Forget this camera**.

---

## 3. One-time setup

### The camera phone
1. Install Mojo Cam on the old phone. Open it and tap **Camera (records video)**.
2. Under **Save videos to:** choose **Internal storage** or **SD card**.
3. Tap **Start camera service**. The screen shows the phone's address and "Ready, waiting for remote".
4. Tick **Start by itself after a restart**. This makes Mojo Cam the phone's home screen, so the camera starts again
   on its own after a power cut or restart. Pick Mojo Cam on the next page.
5. Keep the phone **plugged in**, and set its battery setting for Mojo Cam to **Unrestricted** (Settings → Apps →
   Mojo Cam → Battery).
6. Optional: tick **Watch for motion when nobody is watching** (uses more battery).

The camera's status: **camera asleep** (nobody watching — the camera rests), **camera watching** (looking for motion),
**camera on** (someone is watching or it's recording).

### Connecting your own phone
1. On the camera phone: **Camera → Connect a viewer**. A code appears (it closes after 2 minutes).
2. On your phone: open Mojo Cam → **Remote** → **Scan camera**, and point it at the code.
3. Your phone asks "What should the camera call this phone?" — type a name, for example "Mike's phone".

Each phone gets its own key, so you can later remove one phone without the others having to scan again.
(Phones connected before version 1.0 show **Get my own key** once — tap it, and type a name.)

### Watching from away (owners)
Mojo Cam works on your home Wi-Fi straight away. To also watch when you're out, you need a **home computer**: an
old laptop you already have, or a small Raspberry Pi (about $40–60). It stays on at home and lets your own phones
reach the camera — and nothing else. No outside service carries your picture.

**What you need**
- A **helper**: a family member or friend who is comfortable with computers. They set it up once (about an hour)
  and change one setting on your router. The helper's guide is on the Mojo Cam releases page
  (github.com/DiverBar/mojo-cam).
- The **home computer**: an old laptop or a Raspberry Pi. Best if it does nothing else, but a computer you also use
  for other things works too.

**Setting up your phone**
1. The helper makes a code for your phone on the home computer.
2. On your phone: **Remote** → **Set up away access** → scan the code.
3. Allow the connection when Android asks, and tap **Allow** for background use (see Alerts above).

**After that, nothing to do.** If your home's internet address changes, Mojo Cam picks up the new one by itself
the next time your phone is on your home Wi-Fi (until then, watching from away may stop).

**Giving away or resetting a phone:** tap **Forget away access** while you're at home first — that also removes
it from the home computer.

**Lost or stolen phone:** ask your helper to remove it on the home computer straight away, and remove it from the
camera's **Viewers** list too (see "Removing someone").

**Good to know:** some internet providers (many mobile-data and fixed-wireless home internet services) don't allow
watching from away through home. The helper's setup checks this first and tells you.

### Getting updates
New versions of Mojo Cam appear on the releases page: github.com/DiverBar/mojo-cam/releases. Updates keep your
settings, recordings and connections; nobody has to scan again.

**Android 8 and newer — automatic with Obtainium (recommended):** install the free Obtainium app from its own page,
tap **Add App**, paste `github.com/DiverBar/mojo-cam`, and tap **Add**. Obtainium tells you when a new version is out
and installs it when you tap **Update**.

**Android 7 — by hand** (Obtainium needs Android 8): every so often, open the releases page on the phone, download
the newest `mojo-cam-….apk`, open it and tap **Install**.

**Stay safe:**
- Only download Mojo Cam from the releases page above, never from other download sites.
- If your phone asked you to "Allow from this source" for your browser, turn it off again after installing
  (Settings → Apps → your browser → Install unknown apps).
- Your phone will only accept an update signed by the same maker as the Mojo Cam already on it, so a fake update
  can't replace it.

---

## 4. When something goes wrong

| What you see | What it means | What to do |
|---|---|---|
| Can't reach the camera. Check that it is on and its camera is started. | Your phone can't find the camera phone. | Check the camera phone is on, plugged in, and shows "Ready". If it restarted, wait a minute or two. |
| This phone is on a different Wi-Fi than the camera. | You're on another Wi-Fi. | Switch to your home Wi-Fi. |
| This phone isn't on Wi-Fi. | No Wi-Fi. | At home: connect to your Wi-Fi. Away: set up away access. |
| You're away from the camera's Wi-Fi. To watch from anywhere, set up away access (ask your helper to set it up with the home computer). | Away access isn't set up on this phone. | See "Watching from away". |
| Can't reach home. Check the home computer is on and awake. | The away connection can't get home. | Check the home computer is on and not asleep. |
| Home answers, but the camera doesn't. | The home computer is fine; the camera phone isn't answering. | Check the camera phone is on, plugged in and its camera is started. |
| Another VPN is on. Turn it off to watch from away. | Another private-connection app is running. | Turn the other VPN off. |
| This camera no longer knows this phone. Scan its code again. | This phone was removed from the camera. | Ask an owner for a new code (camera phone: Connect a viewer). |
| Your guest access has ended. Ask the owner for a new invite. | A guest was removed, or the end date passed. | Ask the owner for a new invite. |
| This invite was already used or has run out. | The code was used, or is more than 15 minutes old. | Ask the owner for a new invite. |
| Can't reach the camera. Be on the owner's home Wi-Fi, then scan again. | A guest isn't on the home Wi-Fi (or the Wi-Fi is very slow). | Join the home Wi-Fi, move closer to the router, scan again. |
| This doesn't look like your camera. Scan its code again. | Something answered that isn't your camera. | Don't continue on that Wi-Fi; scan your camera's code at home. |
| This camera needs updating. / The camera needs updating first. | The camera phone has an older Mojo Cam. | Update Mojo Cam on the camera phone. |
| Too many tries. Wait a minute, then try again. | Too many wrong keys from this phone. | Wait a minute. |
| Live view paused after 30 minutes with no taps… | Resting the camera. | Tap anywhere to keep watching. |
| Someone else is talking | Only one person can talk at a time. | Wait and try again. |
| Camera battery is low / very low | The camera phone isn't charging. | Plug it in, check the cable. |
| Camera is unplugged | The charger was disconnected. | Check the charger and cable. |
| Camera phone is hot | It may stop charging. | Give it some air; close the live picture for a while. |
| The camera hasn't answered for 30 minutes | It's off, asleep, or lost Wi-Fi. | Check the camera phone is on, plugged in and its camera is started. |
| Too dark to watch for motion | Not enough light to see movement. | Add some light, or ignore it at night. |

The **Viewers** buttons don't show? Wait a few seconds after opening Remote and scroll down — they appear once the
camera's list has loaded.

---

## 5. Safety and privacy

- **Nothing leaves your home.** The picture, sound and recordings go only between your own phones (and, for away
  access, through your own home computer). No accounts, no cloud, no advertising, no Google services. The one outside contact: the home computer asks public "what's my address" websites over HTTPS to learn your home's internet address; they learn only that your home asked.
- **No passwords to remember.** Phones connect by scanning a code once. Each phone gets its own secret key; the camera
  keeps only a scrambled copy of each key, never the key itself.
- **Locked to your camera.** Every connection is encrypted, and your phone checks it's really talking to *your*
  camera before sending anything.
- **Codes are short-lived.** Connection codes close after 2 minutes and block screenshots. Guest invites work once.
- **Guests can only watch.** The camera itself refuses everything else a guest might try — recordings, talking,
  settings — not just the buttons on their screen. Listening only if you allowed it, and access ends on the date you
  chose.
- **Removing works at once.** A removed phone's picture and sound stop immediately, and its key no longer works.
- **Too many wrong tries** from one place are turned away for a while.

Mojo Cam is free and open-source software (GPL-3.0-or-later).
