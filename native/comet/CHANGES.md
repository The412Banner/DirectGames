comet 0.4.1 (46c9152) by Paweł Lidwin and contributors, Apache-2.0 (LICENSE), https://github.com/imLinguin/comet

Changed for this app, December 2026:
- A library in place of a program: run.rs replaces main.rs (no command line, no imports from other launchers, one account given by the app).
- lib.rs, paths.rs, config.rs: folder and language come from the app, the settings are comet's usual ones.
- components.rs: archives are unpacked with flate2, the note about the version is JSON.
- src/proto is generated from https://github.com/Yepoleb/gog_protocols (CC0) with protobuf-codegen 3.7, lite runtime.
- Cargo.toml: the same versions of reqwest and tungstenite as native/stores.
