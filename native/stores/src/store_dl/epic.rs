//! Epic Games Store downloads over the shared fetch core (`crate::fetch_core`); used by `shop::epic`.
//!
//! - [`manifest`]: ChunksV4/V5 binary and older JSON file lists, and writing one (saves).
//! - [`plan`]: which files (install tags), which chunks, and their addresses.
//! - [`chunk`]: one chunk opened, checked, or packed.
//! - [`driver`]: chunks in, files out.
//!
//! The rules for install tags, chunk checks and updates were ported into Bannerlator from
//! GameNative (`service/epic/EpicDownloadManager.kt`, `manifest/ManifestUtils.kt`), itself derived
//! from Legendary; both are GPL-3.0 and this crate carries the same licence.

pub mod chunk;
pub mod driver;
pub mod manifest;
pub mod plan;

/// The User-Agent of Epic's launcher.
pub const USER_AGENT: &str =
    "UELauncher/11.0.1-14907503+++Portal+Release-Live Windows/10.0.19041.1.256.64bit";
