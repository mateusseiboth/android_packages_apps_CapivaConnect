# CapivaConnect for LineageOS for PCs

The computer's side of **CapivaConnect**, the link between your phone and your PC, in the spirit of
ChromeOS's Phone Hub. It talks to the CapivaConnect phone app (`br.com.capivapp.connect`, on the Play
Store) over the **KDE Connect protocol v8** and the phone app's `kdeconnect.elo.*` extensions, so it
also pairs with KDE Connect, GSConnect and Valent devices for the base features.

On by default for the person's user (the login screen's user never runs it). It can be switched
off in **Settings > Connected devices > CapivaConnect**, and then nothing listens on the network.

## What it does

| Feature | How |
| --- | --- |
| Phone panel | A phone chip in the status bar's status pill (battery when connected). Its panel shows the phone's name, battery ring and signal, a call with answer, decline and silence, what plays (cover, play/pause, next, previous, seek), the latest photos (open in the viewer, save), the notifications with inline reply and their actions, and ring phone, send files, send copied text and open the last link. Before a phone is paired it shows a QR code of the phone app's store page. |
| Notifications | The phone's notifications also post here, with reply, actions and dismissal synced both ways. This computer's notifications go to the phone too (a notification listener granted by the app while it is on), with reply, actions and dismissal back; Settings picks the apps. The phone app shows them when its "PC notifications" function is on. |
| Messages | The phone's SMS conversations (KDE Connect's SMS plugin, version 2): the newest in the panel, all of them in a Messages window with replies and new messages. The phone app sends no contacts: numbers show as they are. |
| Media both ways | The phone's players become media sessions here, one per player: media keys, the status bar's media chip, the shade and the lock screen control them. This computer's media sessions show on the phone (`mpris` as the source), which plays, pauses, skips, seeks and sets the volume. |
| Calls | Ringing, in a call and missed calls as notifications, with answer, decline, silence and hang up. |
| Files and links | Files from the phone land in `Downloads/CapivaConnect`; a link sent to this PC opens in the browser; text goes to the clipboard. "Send to phone" in every app's share menu. Every transfer, both ways, shows one ongoing notification (channel "Files and links", low importance) with a progress bar, bytes and a Cancel action, updated at most twice a second; it turns into a short "sent" or "received" notification (tap opens the received file) or a "couldn't send/receive" one with the reason. Cancel closes the connection; the protocol has no cancel packet, so the other side sees the transfer end early. |
| Clipboard | Text, images and files copied here go to the phone at once (files up to 50 MB, `elo.clipboard.file`); the same from the phone lands on this PC's clipboard. |
| Photos | The phone's 10 newest photos with thumbnails; the full file on demand. |
| Find | Ring the phone from the panel; the phone can ring this PC. |
| Battery | The phone's battery here (with a low battery warning); a laptop's battery on the phone. |

## Pairing

1. Switch CapivaConnect on in Settings. Scan the QR code with the phone and install the app.
2. Open the app on the phone, on the same network. Discovery is UDP 1716 broadcast plus mDNS
   (`_kdeconnect._udp`), both ways; "Add by address" announces this PC to a phone's IP (VPNs).
3. Pair from either side. Both show the same 8 character code; accept when they match. From then
   on only the paired certificate is accepted (TLS 1.2, pinned self-signed EC P-256 certificates).

## Architecture

```
src/org/lineageos/capivaconnect/
  protocol/   packets (org.json), identity, pairing state machine and code, packet types
  core/       this PC's identity, certificate (built by SelfSignedCertificate), trust store,
              main switch (Settings.Secure capiva_connect_enabled), notifications, Downloads
  link/       UDP/TCP discovery and handshake, TLS, device links, payloads, mDNS
  device/     known devices, pairing, pairing notifications
  plugin/     one Plugin per function (Strategy: packet type -> handler)
  hub/        PhoneHub (one state for the panel), PhoneHubService and its contract
  media/      the phone's players as media sessions of this computer
  notifications/  the notification listener and the per-app filter
  service/    ConnectService (foreground, connectedDevice) and the boot receiver
  ui/         Settings screen (Compose), QR code (zxing), messages window, send and share activities
```

- **ConnectService** runs while the switch is on and stops itself, closing every port, when it goes off.
- **The panel** lives in SystemUI (frameworks/base, `desktop/phonehub`). SystemUI binds
  `PhoneHubService` in the person's user (only while the switch is on) with the signature permission
  `org.lineageos.capivaconnect.permission.PHONE_HUB`, and they talk by **Messenger**: one-way
  messages with Bundles, the same pattern as PcWayland's tray. `hub/PhoneHubContract.kt` is the
  contract; SystemUI has a copy (`PhoneHubContract.kt`): change both together. The state goes in
  `MSG_STATE`; the cover and the photo thumbnails, small JPEGs, go in `MSG_ART` and `MSG_PHOTOS`,
  only when they change. The panel's clicks come back as `MSG_COMMAND`.
- Platform signed, in system_ext (not privileged): the signature permissions it needs (secure
  settings, clipboard in the background, starting activities from the background, media sessions
  of other apps, granting its own notification listener) come from the platform certificate. `etc/default-permissions-capivaconnect.xml` grants notifications and local
  network access at first boot; the settings screen asks for them otherwise.

## Checking

No Android build here: `tools/typecheck.sh` compiles the sources with the tree's Kotlin compiler
against the jars of a previous build.

## Credits

- The protocol and link code is ported from the CapivaConnect phone app (formerly Elo), by
  Mateus Seiboth (me), GPL-3.0-or-later.
- [KDE Connect](https://kdeconnect.kde.org/) designed the protocol this app speaks.
- Built on [LineageOS](https://lineageos.org/) and the [Android Open Source Project](https://source.android.com/);
  QR codes by [ZXing](https://github.com/zxing/zxing).

License: GPL-3.0-or-later (`LICENSE`).
