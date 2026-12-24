//! The program around comet's parts, from its main.rs: one account, port 9977, until it is stopped.
use crate::api::{self, gog::overlay::OverlayPeerMessage, notification_pusher::{NotificationPusherClient, PusherEvent}, structs::{Token, UserInfo}};
use crate::proto::galaxy_protocols_webbroker_service::MessageFromTopic;
use crate::{constants, paths};
use protobuf::Message;
use reqwest::Client;
use std::{collections::HashMap, sync::Arc, time::Duration};
use tokio::{net::TcpListener, sync::Mutex};
use tokio_util::sync::CancellationToken;

pub struct Account { pub access_token: String, pub refresh_token: String, pub user_id: String, pub name: String }

/// What happens meanwhile: an achievement a game has unlocked, or word from GOG ("chat", "friends", "presence" ...) as JSON.
pub enum News { Achievement { name: String, text: String, icon: String }, Word { topic: String, content: String } }
pub type Listener = Arc<dyn Fn(News) + Send + Sync>;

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
    let wait = Duration::from_secs(if paths::REDISTS_STORAGE.join("peer").is_dir() { 5 } else { 60 });
    rt.block_on(async { tokio::time::timeout(wait, get_component(c, paths::REDISTS_STORAGE.clone(), Platform::Windows, Component::Peer)).await }).map_err(|_| "GOG does not answer".to_string())?.map_err(|e| e.to_string())
}

/// Answers games' questions to GOG Galaxy on this device. Returns once games can ask. Without
/// [games] it only listens for news.
pub fn start(setup: paths::Setup, account: Account, games: bool, news: Listener) -> Result<Running, String> {
    let _ = paths::SETUP.set(setup);
    let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().thread_name("gog").build().map_err(|e| e.to_string())?;
    let client = client().map_err(|e| e.to_string())?;
    // Without a connection the ones that are here do.
    if games && let Err(e) = libraries(&rt, &client) && !paths::REDISTS_STORAGE.join("peer").is_dir() { return Err(e); }
    let listener = if games { Some(rt.block_on(TcpListener::bind("127.0.0.1:9977")).map_err(|e| e.to_string())?) } else { None };
    let stop = CancellationToken::new();
    let halt = stop.clone();
    let thread = std::thread::Builder::new().name("gog".into()).spawn(move || {
        rt.block_on(serve(listener, client, account, news, halt));
        rt.shutdown_timeout(Duration::from_secs(1));
    }).map_err(|e| e.to_string())?;
    Ok(Running { stop, thread: Some(thread) })
}

async fn listen(mut topics: tokio::sync::broadcast::Receiver<PusherEvent>, mut overlay: tokio::sync::broadcast::Receiver<(u32, OverlayPeerMessage)>, news: Listener) {
    use tokio::sync::broadcast::error::RecvError::Closed;
    loop {
        tokio::select! {
            t = topics.recv() => match t {
                Ok(PusherEvent::Topic(raw, topic)) => if let Ok(p) = NotificationPusherClient::parse_message(&raw) && let Ok(m) = MessageFromTopic::parse_from_bytes(&p.payload) { news(News::Word { topic, content: m.content().into() }) },
                Err(Closed) => break,
                _ => {}
            },
            o = overlay.recv() => match o {
                Ok((_, OverlayPeerMessage::Achievement(a))) => news(News::Achievement { name: a.name.clone(), text: a.description.clone(), icon: a.image_url_unlocked.clone() }),
                Err(Closed) => break,
                _ => {}
            },
        }
    }
}

async fn serve(listener: Option<TcpListener>, client: Client, account: Account, news: Listener, stop: CancellationToken) {
    let user = Arc::new(UserInfo { username: account.name, galaxy_user_id: account.user_id });
    let tokens: constants::TokenStorage = Arc::new(Mutex::new(HashMap::from([(constants::GALAXY_CLIENT_ID.to_string(), Token::new(account.access_token.clone(), account.refresh_token))])));
    let (topics, _) = tokio::sync::broadcast::channel::<PusherEvent>(20);
    let (sender, halt) = (topics.clone(), stop.clone());
    let pusher = tokio::spawn(async move { NotificationPusherClient::new(&account.access_token, sender, halt).await.handle_loop().await });
    let (overlay, heard) = tokio::sync::broadcast::channel::<(u32, OverlayPeerMessage)>(32);
    let listening = tokio::spawn(listen(topics.subscribe(), heard, news));
    let mut games = Vec::new();
    let Some(listener) = listener else { stop.cancelled().await; pusher.abort(); listening.abort(); return };
    loop {
        let socket = tokio::select! {
            a = listener.accept() => match a { Ok((s, _)) => s, Err(_) => { tokio::time::sleep(Duration::from_millis(200)).await; continue } },
            _ = stop.cancelled() => break,
        };
        games.push(tokio::spawn(api::handlers::entry_point(socket, client.clone(), tokens.clone(), user.clone(), topics.subscribe(), overlay.clone(), stop.clone())));
    }
    let _ = tokio::time::timeout(Duration::from_secs(8), async { for g in games { let _ = g.await; } }).await;
    pusher.abort();
    listening.abort();
}
