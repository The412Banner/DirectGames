//! The program around comet's parts, from its main.rs: one account, port 9977, until it is stopped.
use crate::api::{self, gog::overlay::OverlayPeerMessage, notification_pusher::{NotificationPusherClient, PusherEvent}, structs::{Token, UserInfo}};
use crate::{constants, paths};
use reqwest::Client;
use std::{collections::HashMap, sync::Arc, time::Duration};
use tokio::{net::TcpListener, sync::Mutex};
use tokio_util::sync::CancellationToken;

pub struct Account { pub access_token: String, pub refresh_token: String, pub user_id: String, pub name: String }

/// Ends with this: what a game reported last is still sent to GOG, for a few seconds at most.
pub struct Running { stop: CancellationToken, thread: Option<std::thread::JoinHandle<()>> }
impl Drop for Running {
    fn drop(&mut self) {
        self.stop.cancel();
        if let Some(t) = self.thread.take() { let _ = t.join(); }
    }
}

fn client() -> reqwest::Result<Client> {
    Client::builder().user_agent(format!("GOGGalaxyCommunicationService/2.0.13.27 (Windows_32bit) installation_source/gog Comet/{}", env!("CARGO_PKG_VERSION"))).build()
}

/// Loads GOG's libraries for playing with others (27 MB) the first time, and newer ones once a day.
/// They lie in `redist` of the data folder, the way games look for them.
fn libraries(rt: &tokio::runtime::Runtime, c: &Client) -> Result<(), String> {
    use api::gog::components::{Component, Platform, get_component};
    // A slow connection does not hold up a game that has them already.
    let wait = Duration::from_secs(if paths::REDISTS_STORAGE.join("peer").is_dir() { 5 } else { 180 });
    rt.block_on(async { tokio::time::timeout(wait, get_component(c, paths::REDISTS_STORAGE.clone(), Platform::Windows, Component::Peer)).await }).map_err(|_| "GOG does not answer".to_string())?.map_err(|e| e.to_string())
}

/// Answers games' questions to GOG Galaxy on this device. Returns once games can ask.
pub fn start(setup: paths::Setup, account: Account) -> Result<Running, String> {
    let _ = paths::SETUP.set(setup);
    let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().thread_name("gog").build().map_err(|e| e.to_string())?;
    let client = client().map_err(|e| e.to_string())?;
    // Without a connection the ones that are here do.
    if let Err(e) = libraries(&rt, &client) { if !paths::REDISTS_STORAGE.join("peer").is_dir() { return Err(e); } }
    let listener = rt.block_on(TcpListener::bind("127.0.0.1:9977")).map_err(|e| e.to_string())?;
    let stop = CancellationToken::new();
    let halt = stop.clone();
    let thread = std::thread::Builder::new().name("gog".into()).spawn(move || {
        rt.block_on(serve(listener, client, account, halt));
        rt.shutdown_timeout(Duration::from_secs(1));
    }).map_err(|e| e.to_string())?;
    Ok(Running { stop, thread: Some(thread) })
}

async fn serve(listener: TcpListener, client: Client, account: Account, stop: CancellationToken) {
    let user = Arc::new(UserInfo { username: account.name, galaxy_user_id: account.user_id });
    let tokens: constants::TokenStorage = Arc::new(Mutex::new(HashMap::from([(constants::GALAXY_CLIENT_ID.to_string(), Token::new(account.access_token.clone(), account.refresh_token))])));
    let (topics, _) = tokio::sync::broadcast::channel::<PusherEvent>(20);
    let (sender, halt) = (topics.clone(), stop.clone());
    let pusher = tokio::spawn(async move { NotificationPusherClient::new(&account.access_token, sender, halt).await.handle_loop().await });
    let (overlay, _overlay) = tokio::sync::broadcast::channel::<(u32, OverlayPeerMessage)>(32);
    let mut games = Vec::new();
    loop {
        let socket = tokio::select! {
            a = listener.accept() => match a { Ok((s, _)) => s, Err(_) => { tokio::time::sleep(Duration::from_millis(200)).await; continue } },
            _ = stop.cancelled() => break,
        };
        games.push(tokio::spawn(api::handlers::entry_point(socket, client.clone(), tokens.clone(), user.clone(), topics.subscribe(), overlay.clone(), stop.clone())));
    }
    let _ = tokio::time::timeout(Duration::from_secs(8), async { for g in games { let _ = g.await; } }).await;
    pusher.abort();
}
