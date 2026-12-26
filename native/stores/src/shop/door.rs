//! The way from the app into [`super::call`]: `com.directgames.stores.Engine`.

use super::{call, Shop, Task, Vault, Wrong};
use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::jstring;
use jni::{JNIEnv, JavaVM};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

struct App { vm: JavaVM, door: GlobalRef, files: String }
static APP: OnceLock<App> = OnceLock::new();
static SHOPS: OnceLock<Mutex<HashMap<String, Arc<dyn Shop>>>> = OnceLock::new();
static TASKS: OnceLock<Mutex<HashMap<String, Arc<AtomicBool>>>> = OnceLock::new();

/// The app's own folder for the stores' lasting files.
pub fn files() -> &'static str { APP.get().map_or("", |a| a.files.as_str()) }

/// Tells the app something without being asked ("friend", "achievement" ...).
pub fn event(store: &str, what: &str, data: &Value) { ask("event", &[store, what, &data.to_string()]); }

fn ask(method: &str, args: &[&str]) -> Option<String> {
    let app = APP.get()?;
    let mut env = app.vm.attach_current_thread().ok()?;
    let answer = env.with_local_frame(16, |env| -> jni::errors::Result<Option<String>> {
        let words = args.iter().map(|a| env.new_string(a).map(JObject::from)).collect::<Result<Vec<_>, _>>()?;
        let values: Vec<JValue> = words.iter().map(JValue::Object).collect();
        let kind = format!("({})Ljava/lang/String;", "Ljava/lang/String;".repeat(args.len()));
        let o = env.call_method(&app.door, method, kind, &values)?.l()?;
        if o.is_null() { return Ok(None); }
        let s = JString::from(o);
        let t = env.get_string(&s)?.into();
        Ok(Some(t))
    });
    if env.exception_check().unwrap_or(false) { let _ = env.exception_clear(); }
    answer.ok().flatten()
}

struct Kept(String);
impl Vault for Kept {
    fn read(&self) -> Value { ask("read", &[&self.0]).and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(Value::Null) }
    fn write(&self, v: &Value) { ask("write", &[&self.0, &v.to_string()]); }
}

struct Job { id: String, stop: Arc<AtomicBool> }
impl Task for Job {
    fn stop(&self) -> &AtomicBool { &self.stop }
    fn at(&self, done: u64, total: u64) { ask("at", &[&self.id, &done.to_string(), &total.to_string()]); }
    fn says(&self, what: Option<&str>) { ask("says", &[&self.id, what.unwrap_or_default()]); }
}

fn shop(store: &str) -> Option<Arc<dyn Shop>> {
    let mut all = SHOPS.get_or_init(Default::default).lock().ok()?;
    if let Some(s) = all.get(store) { return Some(s.clone()); }
    let vault: Arc<dyn Vault> = Arc::new(Kept(store.into()));
    let s: Arc<dyn Shop> = match store {
        "STEAM" => Arc::new(super::steam::Steam::new(vault)),
        "EPIC" => Arc::new(super::epic::Epic::new(vault)),
        "GOG" => super::gog::Gog::new(vault),
        "AMAZON" => Arc::new(super::amazon::Amazon::new(vault)),
        "XBOX" => Arc::new(super::xbox::Xbox::new(vault)),
        "EA" => Arc::new(super::ea::Ea::new(vault)),
        "UBISOFT" => Arc::new(super::ubisoft::Ubisoft::new(vault)),
        _ => return None,
    };
    all.insert(store.into(), s.clone());
    Some(s)
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_stores_Engine_open(mut env: JNIEnv, _: JClass, door: JObject, files: JString, certificates: JString) {
    let (Ok(vm), Ok(door), Ok(files)) = (env.get_java_vm(), env.new_global_ref(door), env.get_string(&files).map(String::from)) else { return };
    if let Ok(c) = env.get_string(&certificates) { super::http::set_certificates(&String::from(c)); }
    let _ = APP.set(App { vm, door, files });
}

/// Stops the job with this name.
#[no_mangle]
pub extern "system" fn Java_com_directgames_stores_Engine_stop(mut env: JNIEnv, _: JClass, job: JString) {
    let Ok(job) = env.get_string(&job).map(String::from) else { return };
    if let Some(s) = TASKS.get_or_init(Default::default).lock().ok().and_then(|t| t.get(&job).cloned()) { s.store(true, Ordering::Relaxed); }
}

/// Does `what` at `store`; the answer is {"ok": ...} or {"wrong": "words", "kind": "signed_out" | "stopped" | ""}.
#[no_mangle]
pub extern "system" fn Java_com_directgames_stores_Engine_ask(mut env: JNIEnv, _: JClass, store: JString, what: JString, args: JString, job: JString) -> jstring {
    let mut read = |s: &JString| env.get_string(s).map(String::from).unwrap_or_default();
    let (store, what, args, id) = (read(&store), read(&what), read(&args), read(&job));
    let stop = Arc::new(AtomicBool::new(false));
    if !id.is_empty() { if let Ok(mut t) = TASKS.get_or_init(Default::default).lock() { t.insert(id.clone(), stop.clone()); } }
    let task = Job { id: id.clone(), stop };
    // A fault in one store must not take the app along.
    let done = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let args: Value = serde_json::from_str(&args)?;
        call(shop(&store).ok_or_else(|| super::says("This store is not built in"))?.as_ref(), &what, &args, &task)
    })).unwrap_or_else(|_| Err(super::says("The store part of the app had a fault")));
    if !id.is_empty() { if let Ok(mut t) = TASKS.get_or_init(Default::default).lock() { t.remove(&id); } }
    let answer = match done {
        Ok(v) => json!({ "ok": v }),
        Err(w) => json!({ "wrong": w.to_string(), "kind": match w { Wrong::SignedOut => "signed_out", Wrong::Stopped => "stopped", _ => "" } }),
    };
    env.new_string(answer.to_string()).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// A QR code as rows of 0 and 1.
#[no_mangle]
pub extern "system" fn Java_com_directgames_stores_Engine_qr(mut env: JNIEnv, _: JClass, text: JString) -> jstring {
    let text = env.get_string(&text).map(String::from).unwrap_or_default();
    let rows = super::qr::code(&text).unwrap_or_default().iter().map(|r| r.iter().map(|&b| if b { '1' } else { '0' }).collect::<String>()).collect::<Vec<_>>().join("\n");
    env.new_string(rows).map_or(std::ptr::null_mut(), |s| s.into_raw())
}
