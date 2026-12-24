//! A small web server for the tests.

use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Arc;

pub struct Asked { pub method: String, /// With the query, without the first '/'.
    pub path: String, pub headers: Vec<(String, String)>, pub body: Vec<u8> }
impl Asked {
    pub fn header(&self, name: &str) -> Option<&str> { self.headers.iter().find(|(k, _)| k == name).map(|(_, v)| v.as_str()) }
    pub fn text(&self) -> String { String::from_utf8_lossy(&self.body).into_owned() }
}

pub struct Answer { pub code: u16, pub headers: Vec<(String, String)>, pub body: Vec<u8> }
impl Answer {
    pub fn code(code: u16) -> Answer { Answer { code, headers: vec![], body: vec![] } }
    pub fn ok(body: impl Into<Vec<u8>>) -> Answer { Answer { code: 200, headers: vec![], body: body.into() } }
    pub fn json(v: serde_json::Value) -> Answer { Answer::ok(v.to_string()) }
    /// A file, or the stretch of it that was asked for.
    pub fn file(r: &Asked, all: &[u8]) -> Answer {
        let Some((a, b)) = r.header("range").and_then(|h| h.strip_prefix("bytes=")).and_then(|h| h.split_once('-')) else { return Answer::ok(all) };
        let (a, b): (usize, usize) = (a.parse().unwrap(), b.parse().unwrap());
        if b >= all.len() { return Answer::code(416); }
        Answer { code: 206, headers: vec![("Content-Range".into(), format!("bytes {a}-{b}/{}", all.len()))], body: all[a..=b].to_vec() }
    }
    pub fn with(mut self, k: &str, v: &str) -> Answer { self.headers.push((k.into(), v.into())); self }
}

/// Starts it and gives its address with a '/' at the end. It runs until the tests end.
pub fn serve(answer: impl Fn(Asked) -> Answer + Send + Sync + 'static) -> String {
    let door = TcpListener::bind("127.0.0.1:0").unwrap();
    let at = format!("http://{}/", door.local_addr().unwrap());
    let answer = Arc::new(answer);
    std::thread::spawn(move || for s in door.incoming().flatten() { let a = answer.clone(); std::thread::spawn(move || talk(s, a.as_ref())); });
    at
}

fn talk(s: TcpStream, answer: &dyn Fn(Asked) -> Answer) -> Option<()> {
    let mut out = s.try_clone().ok()?;
    let mut lines = BufReader::new(s);
    loop {
        let mut line = String::new();
        if lines.read_line(&mut line).ok()? == 0 { return None; }
        let mut first = line.split_whitespace();
        let (method, path) = (first.next()?.to_string(), first.next()?.trim_start_matches('/').to_string());
        let mut headers = Vec::new();
        loop {
            let mut h = String::new();
            lines.read_line(&mut h).ok()?;
            let Some((k, v)) = h.trim_end().split_once(": ") else { break };
            headers.push((k.to_ascii_lowercase(), v.to_string()));
        }
        let mut asked = Asked { method, path, headers, body: vec![] };
        asked.body = vec![0; asked.header("content-length").and_then(|l| l.parse().ok()).unwrap_or(0)];
        lines.read_exact(&mut asked.body).ok()?;
        let head = asked.method == "HEAD";
        let a = answer(asked);
        let mut text = format!("HTTP/1.1 {} X\r\nContent-Length: {}\r\n", a.code, a.body.len());
        for (k, v) in &a.headers { text += &format!("{k}: {v}\r\n"); }
        out.write_all(text.as_bytes()).ok()?;
        out.write_all(b"\r\n").ok()?;
        if !head { out.write_all(&a.body).ok()?; }
    }
}
