#[macro_use]
extern crate lazy_static;

pub mod api;
pub mod config;
pub mod constants;
pub mod custom_event;
pub mod db;
pub mod paths;
pub mod proto;
mod run;
pub mod workarounds;

pub use run::{Account, Listener, News, Running, start};

lazy_static! {
    pub static ref CONFIG: config::Configuration = Default::default();
    pub static ref LOCALE: String = paths::SETUP.get().map(|s| s.language.clone()).filter(|l| l.contains('-')).unwrap_or_else(|| "en-US".into());
}
