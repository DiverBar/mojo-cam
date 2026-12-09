# Mojo Cam home computer: the helper's guide

This guide is for you, the **helper**: someone comfortable with computers who sets this up once for a household
(about an hour). The owners then only scan a code on their phones.

## What this is

Mojo Cam always works inside the home Wi-Fi. To watch **from away** (on mobile data, from work, on holiday), the
phones need a way into the home network. That way is a **home computer**: an old laptop you already have, or a small
Raspberry Pi, that stays on at home. It runs a small private tunnel (WireGuard).

- Each owner's phone gets its own code (a QR picture). Scanning it once is all the owner does.
- A phone's code opens **only the camera**, and only for Mojo Cam. It cannot reach anything else at home.
- No accounts and no outside servers. Nothing leaves the home.
- It is **optional**. Without it, Mojo Cam still works at home.

## Will it work here?

Away watching needs the home's internet connection to have its **own public address**. Some providers give many homes
one shared address (mobile-data and fixed-wireless home internet often do). Then phones cannot get in from outside,
and this cannot work.

You do not have to work this out yourself: the setup checks and warns you. If it warns, you can ask the provider
for "a public IPv4 address", or stop here. The setup also tells you at the end how to test with a phone.

## What you need

- A **Raspberry Pi 4 or 5** with its power supply and a memory card (16 GB or more), **or** an old laptop.
- It runs **Raspberry Pi OS** (Lite is fine), **Debian** or **Ubuntu**. Other Linux is not covered by this guide.
- It connects to the router with a **cable** if possible (more reliable than Wi-Fi), stays on, and a laptop stays
  plugged in.
- Access to the home **router's settings page** (often a password on a sticker on the router).
- The camera phone, switched on with Mojo Cam running as the camera, on the home Wi-Fi.
- **Mojo Cam 0.9.14 or newer on every owner's phone.** Older versions cannot use a home computer's code: update
  the phones first (see the version under Settings > Apps > Mojo Cam).

**Not yet tested on a real Raspberry Pi.** The kit is checked on a normal Linux computer only. If something does
not work on a Pi, please tell us on the project page.

## Prepare a Raspberry Pi from Windows

Skip this part if you use a laptop that already runs Debian or Ubuntu.

1. On your Windows computer, install **Raspberry Pi Imager** from raspberrypi.com/software.
2. Put the memory card in your computer. In Imager choose your Pi model, then **Raspberry Pi OS Lite (64-bit)**,
   then the card.
3. Make a key for SSH (a key is safer than a password). In Windows Terminal run `ssh-keygen -t ed25519` and press
   Enter at each question. Then show the public key with:

   ```
   type %USERPROFILE%\.ssh\id_ed25519.pub
   ```

   (In PowerShell use `Get-Content $env:USERPROFILE\.ssh\id_ed25519.pub` instead.) Copy that one line.
4. When Imager offers settings, set: a host name (for example `homecomputer`), your user name and a password,
   and the home Wi-Fi if the Pi will not use a cable. Under Services, turn on **SSH**, choose
   "allow public-key authentication only" and paste the line into the box for the public key.
5. Write the card, put it in the Pi, plug in the cable and power.
6. After a minute, open **Windows Terminal** (or PowerShell) and connect. Use the user name and host name you
   chose. For example, with the user `helper` and the host name `homecomputer`:

   ```
   ssh helper@homecomputer.local
   ```

   Answer `yes` to the question about the fingerprint. It logs you in with your key.

   **Never forward SSH (port 22) on the router.** The only thing the router forwards is UDP 51820.

Everything below is typed on the home computer (over `ssh`, or at its keyboard).

## Download and check the kit

Find the newest release on the Mojo Cam releases page: https://github.com/DiverBar/mojo-cam/releases . The commands
below use version 0.9.14. If the releases page shows a different version, replace 0.9.14 with that version
everywhere it appears (in the address and in the file name).

1. Download the kit:

   ```
   wget https://github.com/DiverBar/mojo-cam/releases/download/v0.9.14/mojocam-homebox-0.9.14.tar.gz
   ```

2. Check that it arrived whole. This prints a long line of letters and numbers:

   ```
   sha256sum mojocam-homebox-0.9.14.tar.gz
   ```

   On the releases page, the same version lists the kit's **SHA-256**. Compare the two by eye: they must be
   exactly the same. If they differ, delete the file and download again. Do not go on.

3. Unpack it and go into its folder:

   ```
   tar -xzf mojocam-homebox-0.9.14.tar.gz
   cd homebox
   ```

4. Run the installer. It installs a few packages, then asks its setup questions:

   ```
   sudo bash install.sh
   ```

The setup then asks you, one step at a time:

1. It checks whether the provider shares one address between many homes (see "Will it work here?").
2. It looks for the camera phone. Pick the address the **camera phone shows on its screen**, or type it. Viewer
   phones may also show up in the list: do not pick those.
3. It asks whether the computer is also used for other things (see "Keeping it safe").
4. It sets up the tunnel and the background services.
5. It turns on security updates (and, on a dedicated laptop, turns sleep off).
6. It prints the router steps. They are also below.

## Router settings

Open the router's settings page in a browser (its address is often printed on the router's
sticker). Names differ between routers. Look under **Advanced**, **Applications**, **NAT** or **Port forwarding**.

1. **Port forwarding:** forward **UDP port 51820** to the home computer's address (the setup prints it). Forward
   nothing else. The protocol must be **UDP**.
2. **Two address reservations** (also called "DHCP reservation", "static lease" or "address reservation"), so
   neither address changes after a restart:
   - the **home computer**, at the address the setup printed;
   - the **camera phone**, at the address you picked in step 2.

   On most routers you pick each device from a list of connected devices and tick "reserve". Restart the router
   only if it asks you to.

Then test: `sudo mojocam-box check` should say everything looks right. The last test needs a phone: on an owner's
phone, turn Wi-Fi **off**, open Mojo Cam > Remote, and see if the live picture shows.

## Add the owners' phones

Do this for each owner's phone, with the phone next to you. The phone needs **Mojo Cam 0.9.14 or newer**
before it scans the code; older versions cannot use it.

1. Open the menu (it needs a terminal):

   ```
   sudo mojocam-box
   ```

   Choose **Add a phone**, and type a simple name, for example `dads-phone` (letters, numbers, `-` or `_`).
   You can also type directly: `sudo mojocam-box add dads-phone`.
2. A QR code shows on the screen. If the computer has a desktop, it also opens in its own window, which is easier to scan.
3. On the owner's phone, open Mojo Cam > Remote > **Set up away access** and scan the code.
4. The code disappears after 2 minutes, or when you press Enter. It cannot be shown again: make a new one if needed.

The menu also has **List phones** (who connected and when) and **Check everything is working**.

## Lost or stolen phone

**Do this first, straight away. There are two steps, and both are needed.**

1. **Remove the phone on the home computer.** This closes the way in from away. Open the menu with
   `sudo mojocam-box`, choose **Remove a phone**, pick the phone, and confirm. Or, if you know its name:
   `sudo mojocam-box remove dads-phone`. The phone can never connect through the home computer again.
2. **Also remove it in the camera's Viewers list.** The phone still has its own viewer key for the camera, so it
   could watch on the home Wi-Fi. On the camera phone, or on any owner's phone, open **Viewers**, tap **Remove**
   next to that phone's name, and confirm. Its picture and sound stop at once.

A new phone (or the same one, found) needs a new code from **Add a phone**, and to be added again as a viewer.

Also tell the owners to change their phone's lock and to remove the phone from their accounts, as usual.

## Camera phone replaced

Easiest: **keep the old camera's home address.** In the router, move the address reservation to the new camera
phone (or give the new phone the same address). Then nothing changes for the owners' phones, except that they scan
the new camera's code once, as usual.

If the camera must get a different address:

1. Open the menu: `sudo mojocam-box`
2. Choose **Change the camera's address** and type the new address, as the camera phone shows it.
3. This **removes every phone** from the home computer (their codes pointed at the old address). Make a new code
   for each phone with **Add a phone**.
4. On each owner's phone, tap **Forget away access** first, then scan the new code.

## Keeping it safe

- **A computer that does nothing else is safer.** The kit turns on IPv4 forwarding for the whole computer. The
  kit's own rules still let phones reach only the camera. But on a computer that also routes other networks (for
  example one that runs virtual machines or containers), forwarding is on for those too. Use a **dedicated**
  computer, or run this on a Pi.
- **Updates.** For a dedicated computer, the setup turns on automatic security updates. On Raspberry Pi OS they may
  not include Raspberry Pi's own packages by default. To see what would be installed, run:

  ```
  sudo unattended-upgrade --dry-run --debug
  ```

  It is also a good idea to run `sudo apt update && sudo apt full-upgrade` now and then.
- **Nobody browses on it.** Do not use this computer for web browsing or email. A laptop stays plugged in.
- **Shared computer:** if you said it is used for other things, the setup only changes what is needed and tells
  you what else would be safer, for example turning automatic updates on.

## If setup fails partway: undo and start again

Setup stops if `/etc/wireguard/wg0.conf` already exists, so before a second try, undo the first. These commands
stop what was started and move the old settings aside. If a command says a service does not exist, that is fine.

```
sudo systemctl disable --now wg-quick@wg0.service
sudo systemctl disable --now mojocam-desk.service mojocam-address.timer mojocam-address.service mojocam-forget.path mojocam-forget.service
sudo mv /etc/wireguard/wg0.conf /etc/wireguard/wg0.conf.old
```

Then, from the kit folder (`cd homebox` after unpacking), run the installer again:

```
sudo bash install.sh
```

Or, if the packages are already installed, only the questions:

```
sudo mojocam-box setup
```

The setup makes a new tunnel key, so every owner's phone needs a new code. Delete `wg0.conf.old` later
(`sudo rm /etc/wireguard/wg0.conf.old`): it holds the old private key.

## Where things are

- Settings: `/etc/mojocam-box/box.conf` and `/etc/wireguard/wg0.conf` (root only).
- The kit itself: `/opt/mojocam-box`. The command `mojocam-box` is linked into `/usr/local/bin`.
- Background services: `mojocam-desk`, `mojocam-address` (every 15 minutes) and `mojocam-forget`.
