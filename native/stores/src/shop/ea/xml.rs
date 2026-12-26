//! Just enough XML for EA's messages, manifests and licences: elements, attributes and text.

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Node { pub name: String, pub attrs: Vec<(String, String)>, pub nodes: Vec<Node>, pub text: String }

impl Node {
    pub fn attr(&self, name: &str) -> &str { self.attrs.iter().find(|a| a.0 == name).map_or("", |a| &a.1) }
    pub fn child(&self, name: &str) -> Option<&Node> { self.nodes.iter().find(|n| n.name.eq_ignore_ascii_case(name)) }
    /// The text of a child.
    pub fn of(&self, name: &str) -> &str { self.child(name).map_or("", |n| n.text.trim()) }
    /// Every element of that name, at any depth.
    pub fn all<'a>(&'a self, name: &str, out: &mut Vec<&'a Node>) { for n in &self.nodes { if n.name.eq_ignore_ascii_case(name) { out.push(n); } n.all(name, out); } }
}

pub fn esc(s: &str) -> String { s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;") }
fn plain(s: &str) -> String {
    if !s.contains('&') { return s.into(); }
    let mut out = String::new();
    let mut rest = s;
    while let Some(i) = rest.find('&') {
        out.push_str(&rest[..i]);
        rest = &rest[i..];
        let Some(end) = rest.find(';').filter(|&e| e < 12) else { out.push('&'); rest = &rest[1..]; continue };
        let word = &rest[1..end];
        let c = match word { "amp" => Some('&'), "lt" => Some('<'), "gt" => Some('>'), "quot" => Some('"'), "apos" => Some('\''),
            _ => word.strip_prefix("#x").map(|h| u32::from_str_radix(h, 16)).or_else(|| word.strip_prefix('#').map(str::parse)).and_then(Result::ok).and_then(char::from_u32) };
        match c { Some(c) => { out.push(c); rest = &rest[end + 1..]; } None => { out.push('&'); rest = &rest[1..]; } }
    }
    out + rest
}

/// The first element of `t` with all that is in it.
pub fn read(t: &str) -> Option<Node> {
    let mut open: Vec<Node> = vec![];
    let mut rest = t.trim_start_matches('\u{feff}');
    loop {
        let i = rest.find('<')?;
        if let Some(n) = open.last_mut() { n.text.push_str(&plain(&rest[..i])); }
        rest = &rest[i..];
        if let Some(r) = rest.strip_prefix("<!--") { rest = &r[r.find("-->")? + 3..]; continue; }
        if let Some(r) = rest.strip_prefix("<![CDATA[") { let e = r.find("]]>")?; open.last_mut()?.text.push_str(&r[..e]); rest = &r[e + 3..]; continue; }
        if rest.starts_with("<?") || rest.starts_with("<!") { rest = &rest[rest.find('>')? + 1..]; continue; }
        // A '>' may stand inside quotes.
        let mut quote = None;
        let end = rest.char_indices().find(|&(_, c)| match (quote, c) { (None, '>') => true, (None, '"' | '\'') => { quote = Some(c); false } (Some(q), c) if q == c => { quote = None; false } _ => false })?.0;
        let tag = &rest[1..end];
        rest = &rest[end + 1..];
        let done = if tag.starts_with('/') { true } else {
            let (inner, empty) = match tag.strip_suffix('/') { Some(i) => (i, true), None => (tag, false) };
            let cut = inner.find(char::is_whitespace).unwrap_or(inner.len());
            let mut n = Node { name: inner[..cut].rsplit(':').next()?.into(), ..Default::default() };
            let mut a = inner[cut..].trim_start();
            while let Some(e) = a.find('=') {
                let name = a[..e].trim();
                let v = a[e + 1..].trim_start();
                let q = v.chars().next().filter(|c| *c == '"' || *c == '\'')?;
                let close = v[1..].find(q)? + 1;
                n.attrs.push((name.into(), plain(&v[1..close])));
                a = v[close + 1..].trim_start();
            }
            if open.len() > 64 { return None; }
            open.push(n);
            empty
        };
        if done { let n = open.pop()?; match open.last_mut() { Some(p) => p.nodes.push(n), None => return Some(n) } }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn elements_attributes_and_text() {
        let n = read("\u{feff}<?xml version=\"1.0\"?><!-- x --><a k=\"1 > 0\" l='&quot;&#65;'><b>x &amp; y</b><c/><d><b>2</b></d><![CDATA[<raw>]]></a>").unwrap();
        assert_eq!((n.attr("k"), n.attr("l"), n.of("B"), n.text.as_str()), ("1 > 0", "\"A", "x & y", "<raw>"));
        let mut all = vec![];
        n.all("b", &mut all);
        assert_eq!(all.len(), 2);
        assert_eq!(read(&format!("<x y=\"{}\"/>", esc("<\"&>"))).unwrap().attr("y"), "<\"&>");
    }

    #[test]
    fn broken_text_is_nothing() { for t in ["", "text", "<a>", "<a b=>", "<a><b></a", "</a>", "<a b=\"1>"] { assert!(read(t).is_none(), "{t}"); } }
}
