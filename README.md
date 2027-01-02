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
| Notifications | The phone's notifications also post here, with reply, actions and dismissal synced both ways. A tap on one closes it here and leaves it on the phone (its app lives there). This computer's notifications go to the phone too (a notification listener granted by the app while it is on), with reply, actions and dismissal back; Settings picks the apps. The phone app shows them when its "PC notifications" function is on. An action tapped on either side names its place in the list (`actionIndex`, with the title for peers that match by it). An action tapped on the phone that opens an app opens it here: the PendingIntent goes out with `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS`, the only mode that lets this app's START_ACTIVITIES_FROM_BACKGROUND count. |
| Messages | The phone's SMS conversations (KDE Connect's SMS plugin, version 2): the newest in the panel, all of them in a Messages window with replies and new messages. The phone app sends no contacts: numbers show as they are. |
| Media both ways | The phone's players become media sessions here, one per player: media keys, the status bar's media chip, the shade and the lock screen control them. This computer's media sessions show on the phone (`mpris` as the source), which plays, pauses, skips, seeks and sets the volume. |
| Calls | Ringing, in a call and missed calls as notifications, with answer, decline, silence and hang up. |
| Files and links | Files from the phone land in `Downloads/CapivaConnect`; a link sent to this PC opens in the browser; text goes to the clipboard. "Send to phone" in every app's share menu. Every transfer, both ways, shows one ongoing notification (channel "Files and links", low importance) with a progress bar, bytes and a Cancel action, updated at most twice a second; it turns into a short "sent" or "received" notification (tap opens the received file) or a "couldn't send/receive" one with the reason. Cancel closes the connection; the protocol has no cancel packet, so the other side sees the transfer end early. |
| Clipboard | Text, images and files copied here go to the phone at once (files up to 50 MB, `elo.clipboard.file`); the same from the phone lands on this PC's clipboard. |
| Photos | The phone's 10 newest photos with thumbnails; the full file on demand. |
| Find | Ring the phone from the panel; the phone can ring this PC. |
| Battery | The phone's battery here (with a low battery warning); a laptop's battery on the phone. |
| Remote control | The phone as this computer's touchpad and keyboard (KDE Connect's mousepad plugin, `kdeconnect.mousepad.request`). Off for every phone until the person turns on **Remote control** under that phone in the settings (the notification that shows the first time a phone tries opens them; it has no Allow button). See below. |
| Instant hotspot | When this PC has no internet, it offers to connect through a phone (with its battery and signal) and joins the phone's hotspot; Disconnect forgets it. Off for every phone until the person turns on **Instant hotspot** under it in the settings. See below. |
| Screen on the phone | The phone app shows this computer's screen and controls it with touches (`kdeconnect.elo.screen.*` with the roles of the phone's own mirroring swapped). Needs Remote control on for that phone; the person agrees each time unless they chose **Remember this phone**. See below. |

## Remote control

- **Per phone, off by default.** The switch is stored in the phone's pairing record
  (`remoteInput`), so unpairing drops it and pairing again starts off. A phone that is not allowed
  and sends input gets one notification per connection ("wants to control this computer"; tapping
  it opens the settings, there is no Allow button). The phone is told the state with
  `kdeconnect.mousepad.keyboardstate`: `state: true` when input goes in, else `state: false` with
  `reason` (`not_allowed` or `locked`, an extension other KDE Connect apps ignore), on connect,
  whenever the switch changes and whenever input arrives in a new state (so a phone that tried while
  this PC was locked hears it, and hears `true` once it is unlocked). Each change is logged
  (`CapivaConnect/RemoteInput`, "input from <phone>: open | not_allowed | locked").
- **Only into the person's own session.** Input is dropped while the person's user is not in front
  (`UserManager.isUserForeground`) or the screen is locked (`KeyguardManager.isDeviceLocked`): a
  phone can never type into the lock screen or another user's session.
- **A real mouse and keyboard.** The first input opens a session: a virtual mouse and a virtual
  keyboard made by the input service (`InputManager.createVirtualMouse`/`createVirtualKeyboard`,
  INJECT_EVENTS from the platform signature, uinput inside system_server). Android 17 requires a
  display for every virtual mouse, so the mouse names the default display
  (ASSOCIATE_INPUT_DEVICE_TO_DISPLAY, signature); while the displays form a topology the cursor
  still moves over all of them like a USB mouse's. The keyboard names no display, so keys go to the
  focused window of the focused display. It carries the ids 1209:c0c1 only so the input reader reads
  device/pc's `Vendor_1209_Product_c0c1.idc` (`keyboard.orientationAware = 0`): without it a uinput
  keyboard counts as built in, gets tied to the laptop panel, and the input service gives it up
  after a minute. Moves keep their sub-pixel rest; scrolling uses the high
  resolution wheel, the content following the fingers like on the Linux side (10 phone units per
  notch). `singlehold`/`singlerelease` hold the left button for dragging. Text goes key by key
  through the virtual keyboard's US character map (Shift included); characters no key makes
  (accents, emoji) are injected as text. `specialKey` 1 to 32 follows KDE Connect's table (the
  same as `elod`), with `ctrl`/`alt`/`shift`/`super` held around the key. If the input service
  refuses the virtual keyboard, keys are injected instead. A session whose virtual mouse the input
  service refused is not kept (the error is logged): the next input after 5 s tries again, instead of
  every later packet going nowhere until the phone reconnects.
- **Visible.** An ongoing notification ("is controlling this computer", channel "Remote control")
  shows while a session is open, with Turn off (the same switch). The virtual devices and the
  notification go away after 2 minutes without input, when the phone disconnects or CapivaConnect
  stops. Everything runs on one thread, in packet order.

## Screen on the phone

- **Who.** A paired phone with **Remote control** on (else `screen {streaming: false, reason:
  "not_allowed"}`), while the person's user is in front and unlocked (`locked`), one phone at a time
  (`busy`). The phone app shows "View screen" only when this PC announces `kdeconnect.elo.screen.request`.
- **Consent each time.** `screen.request {start}` opens a dialog: "<phone> wants to see this screen",
  Allow, Don't allow and **Remember this phone**. No answer in a minute, Back or a tap outside is a
  no (`denied`). A remembered phone skips the dialog; **Show the screen without asking** under the
  phone in the settings shows it and turns it off (stored in the pairing record, `screenRemembered`).
- **Capture.** After the yes, a media projection of the main display is granted to the app itself
  (`IMediaProjectionManager.createProjection`, MANAGE_MEDIA_PROJECTION from the platform signature),
  so the status bar's screen sharing chip with its Stop and the privacy indicator come with it. It
  runs in `ScreenShareService`, a foreground service of type `mediaProjection` (CAPTURE_VIDEO_OUTPUT
  meets that type's requirement), with a "<phone> is viewing this screen" notification that has Stop.
- **Stream.** A virtual display (auto mirror) of the projection feeds the H.264 encoder
  (`c2.pc.avc.encoder`, VA-API, then `c2.android.avc.encoder`): no B frames, low latency, VBR at the
  requested `bitrate` (default 6 Mbit/s), `fps` (default 30), a key frame every 2 s and the last frame
  repeated after 100 ms without change; the longest side at most `maxSize` (default 1600), sides
  multiples of 8. Annex-B, SPS and PPS in front of every key frame and an access unit delimiter after
  every frame (the viewer shows a frame as soon as its end arrives), sent as a `-1` payload on its own
  TLS socket (this PC is the TLS server on 1739 to 1764), announced by `screen {streaming: true,
  codec: "h264", width, height, displayId}`. The queue holds at most 150 ms: when late, frames that
  are not key frames are dropped and a key frame replaces what waits. `{sync: true}` asks for a key frame.
- **Touches.** `screen.input` from the watching phone goes through that phone's virtual mouse and
  keyboard (the same session as the touchpad): `down`/`move`/`up` at `x, y` (0 to 1 of the shown
  display) press, drag and release the left button, `rightclick` and `scroll` act at the point,
  `back`/`home`/`recents` are injected as those keys, `key` names a key and `text` is typed. The
  mouse only moves relatively and the pointer speed scales its moves, so pointing moves, waits for
  the cursor (`InputManager.getCursorPosition`), learns the scale and corrects, up to 5 times;
  dragging moves with the learned scale and the release point is corrected.
- **End.** The phone sends `stop` or disconnects, the person taps Stop (notification or status bar
  chip), Remote control of that phone goes off, or this PC locks or switches user (checked every
  second). The phone gets `screen {streaming: false, reason}` (`stopped`, `not_allowed`, `locked`).

## Instant hotspot

- **Per phone, off by default.** The switch is stored in the pairing record (`hotspot`); turning it
  off forgets that phone's hotspot and leaves it if this PC is joined.
- **The offer.** After 15 s without a validated default network, a notification (channel "Instant
  hotspot") offers "No internet. Connect through <phone>?" with the phone's battery and signal as last
  seen (the battery and connectivity plugins, kept after the phone leaves). A phone in reach is offered
  first; otherwise one whose hotspot is known from an earlier answer, with "Turn on the hotspot on the
  phone, then tap Connect". The offer goes away when the internet is back.
- **Connect.** A phone in reach gets `kdeconnect.elo.hotspot.request {start: true}` and answers
  `kdeconnect.elo.hotspot` with `state`: `ready` (with `ssid`, `password`, `security`: `wpa2`, `wpa3`
  or `open`), `waiting` (it asked the person to turn the hotspot on; `ready` follows), `unavailable`
  (`reason: "not_set_up"`: the name and password are not typed in the phone app) or, later, `off`. The
  network is kept in the pairing record (`hotspotNetwork`), so a phone out of reach (no network in
  common, the usual case when this PC is offline) is joined with what it sent last time.
- **Joining.** As the platform app (NETWORK_SETTINGS): Wi-Fi on, `addNetwork` (metered), `connect`.
  "Connected through <phone>" stays with Disconnect. The network is forgotten on Disconnect (the phone
  gets `{stop: true}`), when Wi-Fi leaves it (hotspot off, out of range, another network), when the
  phone says `off`, when the switch goes off, and at the next start if it was left behind.
- **Why the phone does not switch the hotspot on.** A Play Store app cannot: Android's tethering API
  needs TETHER_PRIVILEGED (from Android 16 only the device owner or carrier apps are exempt), and the
  hotspot's name and password cannot be read by an app. A LocalOnlyHotspot has no internet. So the
  person types the hotspot's name and password once in the phone app, and turns it on when asked.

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
  plugin/     one Plugin per function (Strategy: packet type -> handler); screen/ is the screen
              on the phone (consent dialog, projection service, touch strategies)
              hotspot/ is the instant hotspot (offer, Wi-Fi join and forget)
  stream/     H.264 encoder and the time-bounded queue in front of a `-1` payload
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
