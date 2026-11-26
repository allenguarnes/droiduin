//! Whether the Wayland compositor takes GPU buffers: its global list (one `wl_registry`
//! round trip on a short-lived connection of our own, spoken directly on the socket, before any
//! Wayland library is loaded) names `zwp_linux_dmabuf_v1` or the legacy `wl_drm`. Without
//! either, GPU drivers can only present through a software path (Mesa's `wl_shm` one), and a
//! pixman-rendered compositor (a headless cage) is such a case.
//!
//! Wire format: Wayland protocol specification, "Wire Format" (native-endian 32-bit words;
//! header = object id, then size << 16 | opcode; strings are a length including the NUL, padded
//! to 4 bytes).

use std::{
    env, io,
    io::{Read, Write},
    os::unix::net::UnixStream,
    path::PathBuf,
    time::Duration,
};

/// The compositor's answer must come back within this; it normally takes well under 1 ms.
const TIMEOUT: Duration = Duration::from_secs(1);

const DISPLAY: u32 = 1;
const REGISTRY: u32 = 2;
const CALLBACK: u32 = 3;

/// See the module docs. Errors when there is no compositor to ask (or it is only reachable
/// through an inherited `WAYLAND_SOCKET`, which belongs to the process's real connection).
pub fn takes_gpu_buffers() -> io::Result<bool> {
    if env::var_os("WAYLAND_SOCKET").is_some() {
        return Err(io::Error::other(
            "WAYLAND_SOCKET is the app's own connection",
        ));
    }
    let name = env::var_os("WAYLAND_DISPLAY").unwrap_or_else(|| "wayland-0".into());
    let mut path = PathBuf::from(&name);
    if !path.is_absolute() {
        let dir =
            env::var_os("XDG_RUNTIME_DIR").ok_or_else(|| io::Error::other("no XDG_RUNTIME_DIR"))?;
        path = PathBuf::from(dir).join(name);
    }
    let mut socket = UnixStream::connect(path)?;
    socket.set_read_timeout(Some(TIMEOUT))?;
    // wl_display.get_registry(new_id 2), then wl_display.sync(new_id 3).
    let mut request = Vec::with_capacity(24);
    for word in [DISPLAY, 12 << 16 | 1, REGISTRY, DISPLAY, 12 << 16, CALLBACK] {
        request.extend_from_slice(&word.to_ne_bytes());
    }
    socket.write_all(&request)?;
    let mut found = false;
    let mut header = [0u8; 8];
    let mut body = Vec::new();
    loop {
        socket.read_exact(&mut header)?;
        let object = u32::from_ne_bytes(header[..4].try_into().unwrap());
        let word = u32::from_ne_bytes(header[4..].try_into().unwrap());
        let (size, opcode) = ((word >> 16) as usize, word & 0xffff);
        if size < 8 {
            return Err(io::Error::other("bad Wayland message"));
        }
        body.resize(size - 8, 0);
        socket.read_exact(&mut body)?;
        match (object, opcode) {
            (REGISTRY, 0) => found |= is_gpu_buffer_global(&body),
            (CALLBACK, 0) => return Ok(found),
            (DISPLAY, 0) => return Err(io::Error::other("Wayland protocol error")),
            _ => {}
        }
    }
}

/// A `wl_registry.global(name, interface, version)` body names a GPU buffer interface.
fn is_gpu_buffer_global(body: &[u8]) -> bool {
    let Some(len) = body.get(4..8) else {
        return false;
    };
    let len = u32::from_ne_bytes(len.try_into().unwrap()) as usize;
    let Some(interface) = body.get(8..8 + len.saturating_sub(1)) else {
        return false;
    };
    interface == b"zwp_linux_dmabuf_v1" || interface == b"wl_drm"
}

#[cfg(test)]
mod tests {
    use super::*;

    fn global(interface: &str) -> Vec<u8> {
        let mut body = 7u32.to_ne_bytes().to_vec();
        body.extend_from_slice(&(interface.len() as u32 + 1).to_ne_bytes());
        body.extend_from_slice(interface.as_bytes());
        body.push(0);
        while !body.len().is_multiple_of(4) {
            body.push(0);
        }
        body.extend_from_slice(&4u32.to_ne_bytes());
        body
    }

    #[test]
    fn recognizes_gpu_buffer_globals() {
        assert!(is_gpu_buffer_global(&global("zwp_linux_dmabuf_v1")));
        assert!(is_gpu_buffer_global(&global("wl_drm")));
        assert!(!is_gpu_buffer_global(&global("wl_shm")));
        assert!(!is_gpu_buffer_global(&global("wl_drm_extra")));
        assert!(!is_gpu_buffer_global(&[0; 6]));
    }
}
