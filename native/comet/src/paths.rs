use std::path::PathBuf;
use std::sync::OnceLock;

/// Where the app wants it to keep its files, and the user's language.
pub struct Setup { pub data: PathBuf, pub language: String }
pub static SETUP: OnceLock<Setup> = OnceLock::new();

lazy_static! {
    static ref DATA_PATH: PathBuf = SETUP.get().map(|s| s.data.clone()).unwrap_or_else(|| std::env::temp_dir().join("comet"));
    pub static ref GAMEPLAY_STORAGE: PathBuf = DATA_PATH.join("gameplay");
    pub static ref REDISTS_STORAGE: PathBuf = DATA_PATH.join("redist");
    pub static ref WORKAROUNDS: PathBuf = DATA_PATH.join("workarounds");
    pub static ref ACHIEVEMENT_ICONS: PathBuf = DATA_PATH.join("achievements");
}
