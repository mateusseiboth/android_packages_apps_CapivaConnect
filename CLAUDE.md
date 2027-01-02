# CapivaConnect: notes for agents

- Never run `m`/`lunch`/Soong here. Check Kotlin with `tools/typecheck.sh` (JVM at 1.5 GB). No tests in
  this project (the user asked).
- On by default (owner, 2026-12-15): `Settings.Secure capiva_connect_enabled` unset counts as 1; 0 (the person switched it off) means nothing may listen on the network. The headless system user (login screen) never runs the link.
  (ConnectSettings). SystemUI binds PhoneHubService only then; ConnectService stops itself when it goes off.
- The panel is SystemUI's (frameworks/base `desktop/phonehub`). `hub/PhoneHubContract.kt` has a copy in
  SystemUI: change both together. Keep the Bundles small (one-way binder transactions).
- Wire packet types keep the phone app's `kdeconnect.elo.*` names (its protocol/README.md is the contract;
  the phone repo is read only from here). The phone app id is `br.com.capivapp.connect`.
- Plugins are strategies (packet type -> handler); tables over if/else. Names start with an English verb or
  prefix; domain nouns may be Portuguese.
- UI text: English in `res/values`, pt-BR in `res/values-pt`; what happened and what to do, no em dash, no
  design explanations.
- Remote control (`plugin/mousepad`): virtual mouse and keyboard from `InputManager.createVirtualMouse`/
  `createVirtualKeyboard` (INJECT_EVENTS). Android 17: the mouse must name a display, so it names
  `DEFAULT_DISPLAY` (ASSOCIATE_INPUT_DEVICE_TO_DISPLAY; other displays need the caller to own them).
  The keyboard names none (keys follow focus) and carries ids 1209:c0c1 for device/pc's
  `keyboard/Vendor_1209_Product_c0c1.idc`; change both together. Per phone, off by default, stored in the
  pairing record; input only while the person's user is in front and unlocked. Keep those three rules.
  No Allow button anywhere: the per-phone switch in the settings is the only permission (owner).
- Screen on the phone (`plugin/screen`): needs that phone's Remote control on; consent dialog every
  session unless "Remember this phone" (owner: the option must exist, the default is asking). The
  projection is granted by the app itself (MANAGE_MEDIA_PROJECTION) inside a `mediaProjection`
  foreground service; touches reuse the mousepad session (`MousePadPlugin.runOnSession`).
- Instant hotspot (`plugin/hotspot`): per-phone switch, off by default (owner). The PC joins with
  NETWORK_SETTINGS (`addNetwork`/`connect`/`forget`) and must forget the network when done. Phones
  cannot turn their hotspot on for a Play app; do not promise it.
- A PendingIntent sent for a tap on the phone (notification actions and replies, `NotificationSourcePlugin`)
  goes with `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS`: it is the only mode under which the app's
  START_ACTIVITIES_FROM_BACKGROUND counts (ALLOWED ignores it, ALLOW_IF_VISIBLE needs a window). Bare
  `send()` is blocked as a background activity start (#820). Actions are matched by `actionIndex`, then title.
- README in English ending with Credits. Commits: no AI attribution lines.
