//! Messages between a Wine process and the app: one fixed-size packet each, with at most one file
//! descriptor beside it. The C side is wine/winedirect.drv/link.h.

use std::io;
use std::mem::{size_of, zeroed};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};

pub const VERSION: i32 = 1;
pub const SIZE: usize = size_of::<Message>();

pub const ROLE_WINDOWS: i32 = 1;
pub const ROLE_FRAMES: i32 = 2;
pub const ROLE_SHADERS: i32 = 3;

pub mod kind {
    // What the values of the window messages mean stands in link.h.
    pub const HELLO: u32 = 1;
    pub const WELCOME: u32 = 2;
    pub const WINDOW: u32 = 10;
    pub const PIXELS: u32 = 11;
    pub const DAMAGE: u32 = 12;
    pub const GONE: u32 = 13;
    pub const ORDER: u32 = 14;
    pub const CLIENT: u32 = 15;
    pub const CURSOR: u32 = 16;
    pub const WARP: u32 = 17;
    pub const CLIP: u32 = 18;
    pub const MODE: u32 = 19;
    pub const DESKTOP: u32 = 20;
    pub const ALPHA: u32 = 21;
    pub const TYPING: u32 = 22;
    pub const CLIPBOARD: u32 = 23;
    pub const COPIED: u32 = 24;
    pub const WANTED: u32 = 25;
    pub const MOUSE: u32 = 30;
    pub const KEY: u32 = 31;
    pub const TEXT: u32 = 32;
    pub const CLOSE: u32 = 33;
    pub const OFFER: u32 = 34;
    pub const PASTE: u32 = 35;
    pub const MOVE: u32 = 36;
    /// width, height, buffer count, colours (0 = ordinary, 1 = HDR10). The buffers follow, each as a BUFFER packet and then the
    /// handle that Android sends itself.
    pub const SWAPCHAIN: u32 = 40;
    /// buffer number
    pub const BUFFER: u32 = 41;
    /// buffer number, 1 = every frame must be shown (vsync), 0 = newest frame wins, number of the
    /// frame when the game wants to know its time (0 = no); + ready fence
    pub const PRESENT: u32 = 42;
    /// buffer number; + fence that ends when the display is done with it
    pub const RELEASED: u32 = 43;
    /// From the app, at any time: vsync (0 = as the game wants, 1 = on, 2 = off), OpenGL's own
    /// frame graph (0/1)
    pub const OPTIONS: u32 = 44;
    /// To the game: number of a frame, all up to this one are on their way to the display; + fence
    /// that ends when it appears (none: it has)
    pub const SHOWN: u32 = 45;
    /// What an HDR game says about its picture: red x y, green x y, blue x y, white x y (in 1/50000),
    /// brightest nits, darkest 1/10000 nits, brightest point, brightest average
    pub const HDR: u32 = 46;
    /// shaders being built now, shaders finished so far
    pub const SHADERS: u32 = 50;
}

#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Message {
    pub kind: u32,
    pub v: [i32; 15],
}

impl Message {
    pub fn new(kind: u32, values: &[i32]) -> Self {
        let mut v = [0; 15];
        v[..values.len()].copy_from_slice(values);
        Message { kind, v }
    }
}

#[derive(Debug)]
pub enum RecvError {
    /// Nothing to read at the moment (only on a non-blocking read).
    Empty,
    Closed,
    /// The packet has the wrong size.
    Bad(usize),
    Io(io::Error),
}

#[repr(C, align(8))]
struct Control([u8; 64]);

/// `address` for a name in Android's abstract socket namespace.
fn address(name: &str) -> io::Result<(libc::sockaddr_un, libc::socklen_t)> {
    // SAFETY: sockaddr_un is plain data.
    let mut a: libc::sockaddr_un = unsafe { zeroed() };
    if name.is_empty() || name.len() + 1 > a.sun_path.len() {
        return Err(io::ErrorKind::InvalidInput.into());
    }
    a.sun_family = libc::AF_UNIX as _;
    for (d, s) in a.sun_path[1..].iter_mut().zip(name.bytes()) {
        *d = s as _;
    }
    Ok((a, (std::mem::offset_of!(libc::sockaddr_un, sun_path) + 1 + name.len()) as _))
}

fn socket() -> io::Result<OwnedFd> {
    // SAFETY: a new descriptor that nobody else owns.
    unsafe {
        let fd = libc::socket(libc::AF_UNIX, libc::SOCK_SEQPACKET | libc::SOCK_CLOEXEC, 0);
        if fd < 0 { Err(io::Error::last_os_error()) } else { Ok(OwnedFd::from_raw_fd(fd)) }
    }
}

pub fn listen(name: &str) -> io::Result<OwnedFd> {
    let s = socket()?;
    let (a, len) = address(name)?;
    // SAFETY: valid descriptor and address.
    unsafe {
        if libc::bind(s.as_raw_fd(), &a as *const _ as *const _, len) != 0 || libc::listen(s.as_raw_fd(), 16) != 0 {
            return Err(io::Error::last_os_error());
        }
    }
    Ok(s)
}

/// Accepts one connection, only from a process of our own user.
pub fn accept(listener: &OwnedFd) -> io::Result<OwnedFd> {
    // SAFETY: valid descriptors; the peer structure has the size passed.
    unsafe {
        let fd = libc::accept4(listener.as_raw_fd(), std::ptr::null_mut(), std::ptr::null_mut(), libc::SOCK_CLOEXEC);
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        let s = OwnedFd::from_raw_fd(fd);
        let mut peer: libc::ucred = zeroed();
        let mut len = size_of::<libc::ucred>() as libc::socklen_t;
        if libc::getsockopt(fd, libc::SOL_SOCKET, libc::SO_PEERCRED, &mut peer as *mut _ as *mut _, &mut len) != 0 {
            return Err(io::Error::last_os_error());
        }
        if peer.uid != libc::getuid() {
            return Err(io::ErrorKind::PermissionDenied.into());
        }
        Ok(s)
    }
}

pub fn connect(name: &str) -> io::Result<OwnedFd> {
    let s = socket()?;
    let (a, len) = address(name)?;
    // SAFETY: valid descriptor and address.
    if unsafe { libc::connect(s.as_raw_fd(), &a as *const _ as *const _, len) } != 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(s)
}

pub fn send(s: RawFd, message: &Message, fd: Option<RawFd>) -> io::Result<()> {
    // SAFETY: the message and control buffers outlive the call and have the sizes given.
    unsafe {
        let mut iov = libc::iovec { iov_base: message as *const _ as *mut _, iov_len: SIZE };
        let mut control = Control([0; 64]);
        let mut h: libc::msghdr = zeroed();
        h.msg_iov = &mut iov;
        h.msg_iovlen = 1;
        if let Some(fd) = fd {
            h.msg_control = control.0.as_mut_ptr() as *mut _;
            h.msg_controllen = libc::CMSG_SPACE(4) as _;
            let c = libc::CMSG_FIRSTHDR(&h);
            (*c).cmsg_level = libc::SOL_SOCKET;
            (*c).cmsg_type = libc::SCM_RIGHTS;
            (*c).cmsg_len = libc::CMSG_LEN(4) as _;
            std::ptr::write_unaligned(libc::CMSG_DATA(c) as *mut RawFd, fd);
        }
        loop {
            if libc::sendmsg(s, &h, libc::MSG_NOSIGNAL) >= 0 {
                return Ok(());
            }
            let e = io::Error::last_os_error();
            if e.kind() != io::ErrorKind::Interrupted {
                return Err(e);
            }
        }
    }
}

pub fn recv(s: RawFd, wait: bool) -> Result<(Message, Option<OwnedFd>), RecvError> {
    // SAFETY: the buffers outlive the call; a received descriptor is owned by us from then on.
    unsafe {
        // One byte more than a message, so that a longer packet is noticed.
        let mut data = [0u8; SIZE + 1];
        let mut iov = libc::iovec { iov_base: data.as_mut_ptr() as *mut _, iov_len: data.len() };
        let mut control = Control([0; 64]);
        let mut h: libc::msghdr = zeroed();
        h.msg_iov = &mut iov;
        h.msg_iovlen = 1;
        h.msg_control = control.0.as_mut_ptr() as *mut _;
        h.msg_controllen = 64 as _;
        let flags = libc::MSG_CMSG_CLOEXEC | if wait { 0 } else { libc::MSG_DONTWAIT };
        let n = loop {
            let n = libc::recvmsg(s, &mut h, flags);
            if n >= 0 {
                break n as usize;
            }
            let e = io::Error::last_os_error();
            match e.kind() {
                io::ErrorKind::Interrupted => continue,
                io::ErrorKind::WouldBlock => return Err(RecvError::Empty),
                io::ErrorKind::ConnectionReset => return Err(RecvError::Closed),
                _ => return Err(RecvError::Io(e)),
            }
        };
        let mut fd = None;
        let mut c = libc::CMSG_FIRSTHDR(&h);
        while !c.is_null() {
            if (*c).cmsg_level == libc::SOL_SOCKET && (*c).cmsg_type == libc::SCM_RIGHTS {
                let count = ((*c).cmsg_len as usize - libc::CMSG_LEN(0) as usize) / 4;
                for i in 0..count {
                    let raw = std::ptr::read_unaligned((libc::CMSG_DATA(c) as *const RawFd).add(i));
                    fd = Some(OwnedFd::from_raw_fd(raw));
                }
            }
            c = libc::CMSG_NXTHDR(&h, c);
        }
        match n {
            0 => Err(RecvError::Closed),
            SIZE => Ok((std::ptr::read_unaligned(data.as_ptr() as *const Message), fd)),
            _ => Err(RecvError::Bad(n)),
        }
    }
}

/// Waits until `fd` can be read, up to `ms` milliseconds (-1 = no limit).
pub fn wait_readable(fd: RawFd, ms: i32) -> bool {
    let mut p = libc::pollfd { fd, events: libc::POLLIN, revents: 0 };
    // SAFETY: one valid pollfd.
    unsafe { libc::poll(&mut p, 1, ms) > 0 }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Instant;

    fn pair() -> (OwnedFd, OwnedFd) {
        let mut f = [0; 2];
        // SAFETY: two new descriptors.
        unsafe {
            assert_eq!(libc::socketpair(libc::AF_UNIX, libc::SOCK_SEQPACKET, 0, f.as_mut_ptr()), 0);
            (OwnedFd::from_raw_fd(f[0]), OwnedFd::from_raw_fd(f[1]))
        }
    }

    fn raw(s: &OwnedFd, n: usize) {
        let d = vec![7u8; n];
        // SAFETY: valid buffer.
        unsafe { libc::send(s.as_raw_fd(), d.as_ptr() as *const _, n, 0) };
    }

    #[test]
    fn a_message_is_64_bytes() {
        assert_eq!(SIZE, 64);
    }

    #[test]
    fn a_message_and_its_file_arrive() {
        let (a, b) = pair();
        let m = Message::new(kind::PIXELS, &[5, 640, 480]);
        let (extra, _keep) = pair();
        send(a.as_raw_fd(), &m, Some(extra.as_raw_fd())).unwrap();
        send(a.as_raw_fd(), &m, None).unwrap();
        let (r, fd) = recv(b.as_raw_fd(), true).unwrap();
        assert_eq!(r, m);
        assert!(fd.is_some());
        assert!(recv(b.as_raw_fd(), true).unwrap().1.is_none());
    }

    #[test]
    fn wrong_sizes_are_refused() {
        let (a, b) = pair();
        raw(&a, 63);
        raw(&a, 65);
        assert!(matches!(recv(b.as_raw_fd(), true), Err(RecvError::Bad(63))));
        assert!(matches!(recv(b.as_raw_fd(), true), Err(RecvError::Bad(_))));
    }

    #[test]
    fn closing_is_noticed_at_once() {
        let (a, b) = pair();
        assert!(matches!(recv(b.as_raw_fd(), false), Err(RecvError::Empty)));
        send(a.as_raw_fd(), &Message::new(kind::PRESENT, &[0]), None).unwrap();
        drop(a);
        let t = Instant::now();
        assert!(recv(b.as_raw_fd(), true).is_ok());
        assert!(matches!(recv(b.as_raw_fd(), true), Err(RecvError::Closed)));
        assert!(t.elapsed().as_millis() < 100);
    }
}
