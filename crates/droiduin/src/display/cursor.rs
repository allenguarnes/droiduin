//! The pointer's cursor: Android `PointerIcon`s shown as the seat's cursor.
//!
//! A system icon type maps to a CSS cursor name ([`icon_for_type`]). sctk's `ThemedPointer`
//! sends it as a `wp_cursor_shape_device_v1` shape when the compositor has
//! `wp_cursor_shape_manager_v1`, else draws it from the XCursor theme (`XCURSOR_THEME`,
//! `XCURSOR_SIZE`) on its own cursor surface. `TYPE_NULL` hides the cursor. A bitmap icon
//! (`PointerIcon.create`) goes on a separate surface as a `wl_shm` buffer in the window's
//! pixels, mapped to logical size by a viewport (buffer scale 1 without `wp_viewporter`).
//!
//! The cursor is per seat, not per window: the latest request wins, and every
//! `wl_pointer.enter` sets it again (the compositor expects a cursor from the client on
//! entry). Over Droiduin's title bar and resize band (`caption`) the chrome's cursor shows
//! instead; the app's comes back on its content.
//!
//! Spec: cursor-shape-v1, `wl_pointer.set_cursor`.

use std::io;

use smithay_client_toolkit::{
    reexports::protocols::wp::viewporter::client::wp_viewport::WpViewport,
    seat::pointer::{CursorIcon, PointerData},
    shm::slot::{Buffer, SlotPool},
};
use wayland_client::{
    Connection, Proxy,
    protocol::{wl_shm, wl_surface::WlSurface},
};

use super::{
    Display, NoEvents, State, WindowId,
    metrics::{SCALE_DENOM, px_to_logical},
    render::reserve,
    window::px_to_logical_signed,
};

/// What the cursor shows.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) enum Cursor {
    Icon(CursorIcon),
    Hidden,
    /// The image on [`CustomCursor`]'s surface; hot spot in logical units.
    Image {
        hot: (i32, i32),
    },
}

/// The surface of bitmap cursors, made on first use. The buffer stays alive while attached;
/// each new image takes the pool's only slot, or a new pool while the old image is held.
pub(super) struct CustomCursor {
    surface: WlSurface,
    viewport: Option<WpViewport>,
    pool: SlotPool,
    buffer: Option<Buffer>,
}

/// The cursor for an Android `PointerIcon` type (`TYPE_*`); `None` for `TYPE_NULL` (hidden).
/// Unknown types get the default arrow.
pub(super) fn icon_for_type(t: i32) -> Option<CursorIcon> {
    Some(match t {
        0 => return None,
        1001 => CursorIcon::ContextMenu,
        1002 => CursorIcon::Pointer,
        1003 => CursorIcon::Help,
        1004 => CursorIcon::Wait,
        1006 => CursorIcon::Cell,
        1007 => CursorIcon::Crosshair,
        1008 => CursorIcon::Text,
        1009 => CursorIcon::VerticalText,
        1010 => CursorIcon::Alias,
        1011 => CursorIcon::Copy,
        1012 => CursorIcon::NoDrop,
        1013 => CursorIcon::AllScroll,
        1014 => CursorIcon::EwResize,
        1015 => CursorIcon::NsResize,
        1016 => CursorIcon::NeswResize,
        1017 => CursorIcon::NwseResize,
        1018 => CursorIcon::ZoomIn,
        1019 => CursorIcon::ZoomOut,
        1020 => CursorIcon::Grab,
        1021 => CursorIcon::Grabbing,
        // TYPE_ARROW, TYPE_HANDWRITING (a stylus pen, no desktop equivalent), unknown.
        _ => CursorIcon::Default,
    })
}

/// Unpremultiplied ARGB colors (Android `Bitmap.getPixels`) as premultiplied little-endian
/// `ARGB8888` (BGRA bytes).
fn premultiply_into(argb: &[i32], out: &mut [u8]) {
    for (c, px) in argb.iter().zip(out.as_chunks_mut::<4>().0) {
        let c = *c as u32;
        let a = c >> 24;
        let mul = |v: u32| ((v & 0xff) * a + 127) / 255;
        px[0] = mul(c) as u8;
        px[1] = mul(c >> 8) as u8;
        px[2] = mul(c >> 16) as u8;
        px[3] = a as u8;
    }
}

impl Display {
    /// Shows Android pointer icon type `t` (`PointerIcon.TYPE_*`) as the cursor.
    pub fn set_cursor_type(&mut self, t: i32) {
        let cursor = icon_for_type(t).map_or(Cursor::Hidden, Cursor::Icon);
        self.state.set_cursor(&self.conn, cursor);
    }

    /// Shows a `width` x `height` image of unpremultiplied ARGB colors as the cursor, in
    /// `window`'s px, with its hot spot at `hot` px.
    pub fn set_cursor_image(
        &mut self,
        window: WindowId,
        argb: &[i32],
        width: u32,
        height: u32,
        hot: (u32, u32),
    ) -> io::Result<()> {
        let len = width as usize * height as usize;
        if width == 0 || height == 0 || argb.len() < len {
            return Err(io::Error::other("bad cursor image"));
        }
        let s = &mut self.state;
        let scale_120 = s.win(window).map_or(SCALE_DENOM, |w| w.size.scale_120);
        let qh = self.queue.handle();
        if s.custom_cursor.is_none() {
            let surface = s.compositor.create_surface(&qh);
            let viewport = s
                .viewporter
                .as_ref()
                .map(|v| v.get_viewport(&surface, &qh, NoEvents));
            let pool = SlotPool::new(len * 4, &s.shm).map_err(io::Error::other)?;
            s.custom_cursor = Some(CustomCursor {
                surface,
                viewport,
                pool,
                buffer: None,
            });
        }
        let c = s.custom_cursor.as_mut().expect("made above");
        // The previous image may still be on screen: its buffer goes when released, and the
        // pool grows only if nothing in it is held.
        let held = c
            .buffer
            .take()
            .is_some_and(|b| b.slot().has_active_buffers());
        reserve(&mut c.pool, &s.shm, 1, len * 4, held)?;
        let (buffer, canvas) = c
            .pool
            .create_buffer(
                width as i32,
                height as i32,
                width as i32 * 4,
                wl_shm::Format::Argb8888,
            )
            .map_err(io::Error::other)?;
        premultiply_into(&argb[..len], canvas);
        buffer.attach_to(&c.surface).map_err(io::Error::other)?;
        let scale_120 = match &c.viewport {
            Some(v) => {
                v.set_destination(
                    px_to_logical(width, scale_120).max(1) as i32,
                    px_to_logical(height, scale_120).max(1) as i32,
                );
                scale_120
            }
            None => SCALE_DENOM,
        };
        if c.surface.version() >= 4 {
            c.surface.damage_buffer(0, 0, width as i32, height as i32);
        } else {
            c.surface.damage(0, 0, i32::MAX, i32::MAX);
        }
        c.surface.commit();
        c.buffer = Some(buffer);
        let hot = (
            px_to_logical_signed(hot.0 as i32, scale_120),
            px_to_logical_signed(hot.1 as i32, scale_120),
        );
        self.state.set_cursor(&self.conn, Cursor::Image { hot });
        Ok(())
    }
}

impl State {
    fn set_cursor(&mut self, conn: &Connection, cursor: Cursor) {
        if cursor != self.cursor || matches!(cursor, Cursor::Image { .. }) {
            self.cursor = cursor;
            if crate::run::verbose() {
                match cursor {
                    Cursor::Icon(icon) => eprintln!("I/droiduin: cursor {}", icon.name()),
                    Cursor::Hidden => eprintln!("I/droiduin: cursor hidden"),
                    Cursor::Image { hot } => {
                        eprintln!("I/droiduin: cursor image hot={},{}", hot.0, hot.1)
                    }
                }
            }
            self.apply_cursor(conn);
        }
    }

    /// Sets the cursor for the pointer's latest enter (no-op before one).
    pub(super) fn apply_cursor(&self, conn: &Connection) {
        let Some(p) = &self.pointer else {
            return;
        };
        // Window chrome under the pointer shows its own cursor over the app's; a captured
        // pointer shows none.
        let cursor = if self.capture.captured().is_some() {
            Cursor::Hidden
        } else {
            self.chrome_cursor.map_or(self.cursor, Cursor::Icon)
        };
        // Errors: no enter yet (the next enter applies it), or a theme without the cursor.
        let _ = match cursor {
            Cursor::Icon(icon) => p.set_cursor(conn, icon).map_err(drop),
            Cursor::Hidden => p.hide_cursor().map_err(drop),
            Cursor::Image { hot } => {
                let serial = p
                    .pointer()
                    .data::<PointerData<()>>()
                    .and_then(|d| d.latest_enter_serial());
                match (serial, &self.custom_cursor) {
                    (Some(serial), Some(c)) => {
                        p.pointer()
                            .set_cursor(serial, Some(&c.surface), hot.0, hot.1);
                        Ok(())
                    }
                    _ => Err(()),
                }
            }
        };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn android_types_map_to_css_cursors() {
        let cases = [
            (1000, Some(CursorIcon::Default)),
            (1002, Some(CursorIcon::Pointer)),
            (1008, Some(CursorIcon::Text)),
            (1007, Some(CursorIcon::Crosshair)),
            (1020, Some(CursorIcon::Grab)),
            (1021, Some(CursorIcon::Grabbing)),
            (1014, Some(CursorIcon::EwResize)),
            (1015, Some(CursorIcon::NsResize)),
            (1016, Some(CursorIcon::NeswResize)),
            (1017, Some(CursorIcon::NwseResize)),
            (1004, Some(CursorIcon::Wait)),
            (1003, Some(CursorIcon::Help)),
            (1001, Some(CursorIcon::ContextMenu)),
            (1010, Some(CursorIcon::Alias)),
            (1011, Some(CursorIcon::Copy)),
            (1012, Some(CursorIcon::NoDrop)),
            (1013, Some(CursorIcon::AllScroll)),
            (1018, Some(CursorIcon::ZoomIn)),
            (1019, Some(CursorIcon::ZoomOut)),
            (1022, Some(CursorIcon::Default)),
            (0, None),
            (-1, Some(CursorIcon::Default)),
        ];
        for (t, want) in cases {
            assert_eq!(icon_for_type(t), want, "type {t}");
        }
    }

    #[test]
    fn premultiplies_to_bgra() {
        let mut out = [0u8; 8];
        premultiply_into(&[0x80ff8000u32 as i32, 0xff102030u32 as i32], &mut out);
        assert_eq!(out, [0x00, 0x40, 0x80, 0x80, 0x30, 0x20, 0x10, 0xff]);
    }
}
