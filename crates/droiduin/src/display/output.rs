//! Outputs (monitors) as Android's `Display` sees them: the modes of the output a window is
//! on (the one it entered last, else the first one), and an [`Event::Outputs`] whenever an
//! output appears, changes or goes away.
//!
//! With a render scale (`metrics`) a window has more px than the part of the output it
//! covers, so the modes' sizes grow by the same ratio: the app's display stays as large as
//! its windows can get (players cap the video size they pick at the display's).
//!
//! Spec: wl_output v4 (`mode` events: size in px, refresh in mHz, the current flag).

use smithay_client_toolkit::output::{OutputHandler, OutputState};
use wayland_client::{Connection, QueueHandle, protocol::wl_output};

use super::{
    Display, Event, State, WindowId,
    metrics::{buffer_scale_120, initial_scale_120},
};

/// One mode of an output.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(crate) struct OutputMode {
    pub width: i32,
    pub height: i32,
    /// Refresh rate in mHz; 0 when the output has none (virtual outputs).
    pub refresh_mhz: i32,
}

impl Display {
    /// The modes of the output `window` is on and the index of the current one; `None`
    /// without outputs, or when the output named no mode.
    pub(crate) fn output_modes(&self, window: WindowId) -> Option<(Vec<OutputMode>, usize)> {
        let s = &self.state;
        let output = s
            .win(window)
            .and_then(|w| w.output.clone())
            .or_else(|| s.output.outputs().next())?;
        let info = s.output.info(&output)?;
        // Buffer px per output px: 1 without a render scale.
        let host = s.win(window).map_or_else(
            || initial_scale_120([info.scale_factor]),
            |w| w.size.host_scale_120,
        );
        let buffer = buffer_scale_120(host, s.scaling());
        let px = |v: i32| (v as i64 * buffer as i64 / host.max(1) as i64) as i32;
        let modes: Vec<OutputMode> = info
            .modes
            .iter()
            .map(|m| OutputMode {
                width: px(m.dimensions.0),
                height: px(m.dimensions.1),
                refresh_mhz: m.refresh_rate,
            })
            .collect();
        let current = info.modes.iter().position(|m| m.current).unwrap_or(0);
        (!modes.is_empty()).then_some((modes, current))
    }
}

impl OutputHandler for State {
    fn output_state(&mut self) -> &mut OutputState {
        &mut self.output
    }
    fn new_output(&mut self, _: &Connection, _: &QueueHandle<Self>, _: wl_output::WlOutput) {
        self.events.push_back(Event::Outputs);
    }
    fn update_output(&mut self, _: &Connection, _: &QueueHandle<Self>, _: wl_output::WlOutput) {
        self.events.push_back(Event::Outputs);
    }
    fn output_destroyed(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        output: wl_output::WlOutput,
    ) {
        for w in self.windows.iter_mut().flatten() {
            if w.output.as_ref() == Some(&output) {
                w.output = None;
            }
            w.visibility.touch();
        }
        self.events.push_back(Event::Outputs);
    }
}
