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
- README in English ending with Credits. Commits: no AI attribution lines.
