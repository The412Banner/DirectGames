//! Steam's community guides, from its public pages and without an account (while a game runs with
//! Steam's own client, ours is signed out). After Bannerlator's SteamGuides.

use crate::shop::{http, says, Res};
use serde_json::{json, Value};

fn page(url: &str) -> Res<String> {
    let r = http::client().get(url).header("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome Mobile").header("Accept-Language", "en");
    http::send(r)?.map_err(|r| http::refusal(&r))?.text().map_err(|_| says("The connection broke off"))
}

pub fn list(app: u32) -> Res<Value> { Ok(read_list(&page(&format!("https://steamcommunity.com/app/{app}/guides/?browsefilter=toprated&l=english"))?)) }
pub fn one(id: &str) -> Res<Value> {
    if id.is_empty() || !id.bytes().all(|b| b.is_ascii_digit()) { return Err(says("There is no such guide")); }
    read_one(&page(&format!("https://steamcommunity.com/sharedfiles/filedetails/?id={id}&l=english"))?).ok_or_else(|| says("This guide cannot be read"))
}

/// What stands between two texts, the first of them searched from the start.
fn between<'a>(t: &'a str, a: &str, b: &str) -> Option<&'a str> { let i = t.find(a)? + a.len(); Some(&t[i..i + t[i..].find(b)?]) }
/// The inside of the element with this class.
fn class<'a>(t: &'a str, name: &str, end: &str) -> Option<&'a str> { let t = &t[t.find(&format!("class=\"{name}\""))?..]; between(t, ">", end) }

fn read_list(html: &str) -> Value {
    let mut out: Vec<Value> = vec![];
    for b in html.split("class=\"workshopItemCollectionContainer\"").skip(1) {
        let Some(id) = between(b, "data-publishedfileid=\"", "\"").filter(|i| i.bytes().all(|c| c.is_ascii_digit())) else { continue };
        let title = words(class(b, "workshopItemTitle", "</div>").unwrap_or(""));
        if title.is_empty() || out.iter().any(|g| g["id"] == id) { continue; }
        let picture = b.find("class=\"workshopItemPreviewImage").and_then(|i| between(&b[i..], "src=\"", "\"")).map(|p| p.replace("&amp;", "&")).filter(|p| p.starts_with("https://"));
        let rating = b.find("-star.png").and_then(|i| b[..i].chars().last()?.to_digit(10)).filter(|n| *n <= 5);
        out.push(json!({ "id": id, "title": title, "author": words(class(b, "workshopItemAuthorName", "</div>").or_else(|| class(b, "workshopItemAuthorName", "</span>")).unwrap_or("")).trim_start_matches("by ").trim(), "text": words(class(b, "workshopItemShortDesc", "</div>").unwrap_or("")), "rating": rating, "picture": picture }));
    }
    out.into()
}

fn read_one(html: &str) -> Option<Value> {
    let start = html.find("<div class=\"guide subSections\">")?;
    let body = &html[start..];
    let body = &body[..body.find("<div id=\"-1\">").unwrap_or(body.len())];
    let title = words(class(html, "workshopItemTitle", "</div>").unwrap_or(""));
    let intro = html.find("class=\"guideTopDescription\"").and_then(|i| between(&html[i..], ">", "</div>")).unwrap_or("");
    let safe = clean(&format!("<p class=\"intro\">{intro}</p>{body}"));
    Some(json!({ "title": title, "html": format!("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>{STYLE}</style></head><body><h1>{}</h1>{safe}</body></html>", title.replace('&', "&amp;").replace('<', "&lt;")) }))
}

const STYLE: &str = "body{background:#14161a;color:#e8eaee;font-family:sans-serif;font-size:16px;line-height:1.55;margin:0;padding:12px 22px 40px;overflow-wrap:anywhere}h1{font-size:22px}.intro{color:#9aa3ad}.subSectionTitle{font-size:19px;font-weight:700;margin:26px 0 8px;padding-bottom:6px;border-bottom:1px solid #3a4048}img{max-width:100%;height:auto;float:none!important;display:block;margin:8px 0}a{color:#7cc4ff;text-decoration:none}iframe,object,embed,form{display:none}.bb_h1,.bb_h2,.bb_h3{font-weight:700;margin:14px 0 6px}blockquote{border-left:3px solid #3a4048;margin:8px 0;padding-left:10px}table,.bb_table{max-width:100%}";

/// Takes programs and frames out; the page is only for reading.
fn clean(t: &str) -> String {
    let mut out = t.to_string();
    for tag in ["script", "iframe", "style", "object", "form"] {
        let mut from = 0;
        while let Some(i) = find_low(&out[from..], &format!("<{tag}")).map(|i| i + from) {
            let end = find_low(&out[i..], &format!("</{tag}>")).map_or(out.len(), |e| i + e + tag.len() + 3);
            out.replace_range(i..end, "");
            from = i;
        }
    }
    out
}
fn find_low(t: &str, what: &str) -> Option<usize> { t.as_bytes().windows(what.len()).position(|w| w.eq_ignore_ascii_case(what.as_bytes())) }

/// HTML to plain words.
fn words(html: &str) -> String {
    let mut out = String::new();
    let mut inside = false;
    for c in html.chars() { match c { '<' => { inside = true; out.push(' '); } '>' if inside => inside = false, c if !inside => out.push(c), _ => {} } }
    for (a, b) in [("&quot;", "\""), ("&#39;", "'"), ("&#039;", "'"), ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " "), ("\u{a0}", " "), ("&amp;", "&")] { out = out.replace(a, b); }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_list_and_a_guide_are_read() {
        let l = read_list(r#"x<div class="workshopItemCollectionContainer" ><div class="ugc" data-publishedfileid="123"><div class="workshopItemPreviewHolder"><img class="workshopItemPreviewImage" src="https://a.b/p.jpg?x=1&amp;y=2"></div><img class="fileRating" src="https://a.b/images/sharedfiles/4-star.png?v=2"><div class="workshopItemTitle">All &amp; more</div><div class="workshopItemShortDesc">Short <br>words</div><div class="workshopItemAuthorName">by <span>Ann</span></div></div></div>
            <div class="workshopItemCollectionContainer"><div data-publishedfileid="124"><div class="workshopItemTitle">Two</div></div>"#);
        assert_eq!(l[0], json!({ "id": "123", "title": "All & more", "author": "Ann", "text": "Short words", "rating": 4, "picture": "https://a.b/p.jpg?x=1&y=2" }));
        assert_eq!((&l[1]["title"], &l[1]["rating"], &l[1]["picture"]), (&json!("Two"), &Value::Null, &Value::Null));
        let g = read_one(r#"<div class="workshopItemTitle">A &lt;Guide</div><div class="guideTopDescription" id="d">Intro</div><div class="guide subSections"><div class="subSectionTitle">One</div><SCRIPT>bad()</script>Text</div><div id="-1">rest"#).unwrap();
        let h = g["html"].as_str().unwrap();
        assert!(g["title"] == "A <Guide" && h.contains("Intro") && h.contains("One") && h.contains("Text") && !h.contains("bad()") && !h.contains("rest") && h.contains("A &lt;Guide"));
        assert!(read_one("<html>sign in</html>").is_none() && one("12a").is_err());
    }

    /// Reads Steam's public pages: `cargo test --lib live_guides -- --ignored`.
    #[test]
    #[ignore]
    fn live_guides() {
        let l = list(620).unwrap();
        println!("{} guides, first {}", l.as_array().unwrap().len(), l[0]);
        assert!(l[0]["rating"].is_u64() && l.as_array().unwrap().len() > 5 && l.as_array().unwrap().iter().all(|g| g["title"].as_str().unwrap().len() > 1));
        let g = one(l[0]["id"].as_str().unwrap()).unwrap();
        println!("{} : {} bytes", g["title"], g["html"].as_str().unwrap().len());
        assert!(g["html"].as_str().unwrap().len() > 2000);
    }
}
