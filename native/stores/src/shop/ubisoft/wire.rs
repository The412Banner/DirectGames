//! Messages as Ubisoft writes them (protobuf), by field number.

#[derive(Default, Clone)]
pub struct Msg(pub Vec<u8>);

fn varint(mut n: u64, out: &mut Vec<u8>) { while n > 0x7f { out.push(n as u8 | 0x80); n >>= 7; } out.push(n as u8); }

impl Msg {
    pub fn new() -> Self { Msg(vec![]) }
    fn key(mut self, field: u32, wire: u8) -> Self { varint((field as u64) << 3 | wire as u64, &mut self.0); self }
    pub fn uint(self, field: u32, v: u64) -> Self { let mut m = self.key(field, 0); varint(v, &mut m.0); m }
    pub fn bytes(self, field: u32, v: &[u8]) -> Self { let mut m = self.key(field, 2); varint(v.len() as u64, &mut m.0); m.0.extend_from_slice(v); m }
    pub fn text(self, field: u32, v: &str) -> Self { self.bytes(field, v.as_bytes()) }
    pub fn msg(self, field: u32, v: Msg) -> Self { self.bytes(field, &v.0) }
    pub fn float(self, field: u32, v: f32) -> Self { let mut m = self.key(field, 5); m.0.extend_from_slice(&v.to_le_bytes()); m }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Value<'a> { Int(u64), Bytes(&'a [u8]) }

/// Every field of a message in its order; empty when it is none.
#[derive(Debug, Clone, Default)]
pub struct Fields<'a>(pub Vec<(u32, Value<'a>)>);

fn read(b: &[u8], i: &mut usize) -> Option<u64> {
    let (mut r, mut shift) = (0u64, 0);
    loop {
        let c = *b.get(*i)?;
        *i += 1;
        if shift >= 64 { return None; }
        r |= ((c & 0x7f) as u64) << shift;
        if c & 0x80 == 0 { return Some(r); }
        shift += 7;
    }
}

fn all(b: &[u8]) -> Option<Vec<(u32, Value<'_>)>> {
    let (mut out, mut i) = (vec![], 0);
    while i < b.len() {
        let key = read(b, &mut i)?;
        let mut take = |n: usize| { let v = b.get(i..i.checked_add(n)?)?; i += n; Some(v) };
        let v = match key & 7 {
            1 => Value::Int(u64::from_le_bytes(take(8)?.try_into().ok()?)),
            5 => Value::Int(u32::from_le_bytes(take(4)?.try_into().ok()?) as u64),
            0 => Value::Int(read(b, &mut i)?),
            2 => { let n = read(b, &mut i)? as usize; let v = b.get(i..i.checked_add(n)?)?; i += n; Value::Bytes(v) }
            _ => return None,
        };
        out.push(((key >> 3) as u32, v));
    }
    Some(out)
}

impl<'a> Fields<'a> {
    pub fn of(b: &'a [u8]) -> Fields<'a> { Fields(all(b).unwrap_or_default()) }
    fn first(&self, field: u32) -> Option<Value<'a>> { self.0.iter().find(|(n, _)| *n == field).map(|(_, v)| *v) }
    pub fn has(&self, field: u32) -> bool { self.first(field).is_some() }
    pub fn num(&self, field: u32) -> Option<u64> { match self.first(field)? { Value::Int(v) => Some(v), _ => None } }
    pub fn bytes(&self, field: u32) -> Option<&'a [u8]> { match self.first(field)? { Value::Bytes(b) => Some(b), _ => None } }
    pub fn text(&self, field: u32) -> String { self.bytes(field).map(|b| String::from_utf8_lossy(b).into_owned()).unwrap_or_default() }
    pub fn sub(&self, field: u32) -> Option<Fields<'a>> { self.bytes(field).map(Fields::of) }
    pub fn subs(&self, field: u32) -> Vec<&'a [u8]> { self.0.iter().filter_map(|(n, v)| match v { Value::Bytes(b) if *n == field => Some(*b), _ => None }).collect() }
    pub fn nums(&self, field: u32) -> Vec<u64> { self.0.iter().filter_map(|(n, v)| match v { Value::Int(x) if *n == field => Some(*x), _ => None }).collect() }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn messages_come_back_as_they_were() {
        let m = Msg::new().uint(1, 300).msg(2, Msg::new().text(1, "a").text(1, "b")).uint(3, 0).float(4, 1.0);
        let f = Fields::of(&m.0);
        assert_eq!((f.num(1), f.num(3), f.num(4), f.has(5)), (Some(300), Some(0), Some(1.0f32.to_bits() as u64), false));
        assert_eq!(f.sub(2).unwrap().subs(1), [b"a", b"b"]);
        assert!(Fields::of(&[0x12, 0xff, 1]).0.is_empty() && Fields::of(&[0x0f]).0.is_empty());
    }
}
