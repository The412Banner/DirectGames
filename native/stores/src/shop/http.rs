//! Small requests to the stores.

use super::{says, Res, Wrong};
use reqwest::blocking::{Client, RequestBuilder, Response};
use serde_json::Value;
use std::sync::{OnceLock, RwLock};
use std::time::Duration;

pub fn client() -> &'static Client {
    static C: OnceLock<Client> = OnceLock::new();
    // Certificates are built in; nothing of Android's is needed.
    C.get_or_init(|| Client::builder().timeout(Duration::from_secs(60)).connect_timeout(Duration::from_secs(20)).build().expect("web client"))
}

/// What the store answered, when it did not say yes.
#[derive(Debug)]
pub struct Refused { pub code: u16, pub body: String }

/// Sends; the outer error is no connection, the inner one a refusal.
pub fn send(r: RequestBuilder) -> Res<Result<Response, Refused>> {
    let a = r.send().map_err(|e| says(if e.is_timeout() { "The store does not answer" } else { "No connection to the store" }))?;
    let code = a.status().as_u16();
    Ok(if (200..300).contains(&code) { Ok(a) } else { Err(Refused { code, body: a.text().unwrap_or_default() }) })
}

/// Sends and takes the answer apart. 401 means signing in again.
pub fn json(r: RequestBuilder) -> Res<Value> {
    match send(r)? {
        Ok(a) => Ok(serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?),
        Err(r) => Err(refusal(&r)),
    }
}

pub fn refusal(r: &Refused) -> Wrong {
    match r.code { 401 => Wrong::SignedOut, 429 => says("The store wants a pause. Try again in a few minutes"), 500..=599 => says("The store does not answer right now"), c => says(format!("The store refused ({c})")) }
}

static CA: RwLock<Option<String>> = RwLock::new(None);
/// The file of certificates the older parts of the engine ask for.
pub fn set_certificates(path: &str) { if let Ok(mut c) = CA.write() { *c = Some(path.into()); } }
pub fn certificates() -> String { CA.read().ok().and_then(|c| c.clone()).unwrap_or_default() }
