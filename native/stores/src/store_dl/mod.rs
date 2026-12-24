//! The fast downloads built on [`crate::fetch_core`]: Epic, GOG's chunks, and whole files (Amazon,
//! GOG's first generation). Grown out of Bannerlator's engine.

pub mod epic;
pub mod gog;
pub mod whole;

/// Ending of a file that is not whole yet.
pub const PART: &str = ".dgpart";
