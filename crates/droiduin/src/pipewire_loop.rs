//! A PipeWire main loop on a thread of its own, driven through a channel: the shape audio
//! (`crate::audio`) and the camera (`crate::camera`) share. Each owner keeps its own
//! connection, so a camera reached through the portal's restricted remote and audio on the
//! default daemon never mix.

use std::{sync::mpsc, thread};

use pipewire as pw;

/// Spawns thread `name` running a PipeWire main loop. `setup` builds the thread's state there
/// (typically connecting a core; it may run the loop itself for round trips); its error is
/// returned here. Then each message sent through the returned sender is handed to `handle`
/// on that thread, with the state.
pub(crate) fn spawn<M, S>(
    name: &str,
    setup: impl FnOnce(&pw::main_loop::MainLoopRc, &pw::context::ContextRc) -> Result<S, String>
    + Send
    + 'static,
    handle: impl Fn(M, &S) + Send + 'static,
) -> Result<pw::channel::Sender<M>, String>
where
    M: Send + 'static,
    S: 'static,
{
    let (ready_tx, ready_rx) = mpsc::channel();
    let (tx, rx) = pw::channel::channel();
    thread::Builder::new()
        .name(name.into())
        .spawn(move || {
            pw::init();
            let state = pw::main_loop::MainLoopRc::new(None)
                .and_then(|mainloop| {
                    let context = pw::context::ContextRc::new(&mainloop, None)?;
                    Ok((mainloop, context))
                })
                .map_err(|e| e.to_string())
                .and_then(|(mainloop, context)| {
                    let state = setup(&mainloop, &context)?;
                    Ok((mainloop, context, state))
                });
            let (mainloop, _context, state) = match state {
                Ok(parts) => parts,
                Err(e) => {
                    let _ = ready_tx.send(Err(e));
                    return;
                }
            };
            let _ = ready_tx.send(Ok(()));
            let _receiver = rx.attach(mainloop.loop_(), move |message| handle(message, &state));
            mainloop.run();
        })
        .map_err(|e| e.to_string())?;
    ready_rx
        .recv()
        .map_err(|_| "PipeWire thread exited".to_owned())??;
    Ok(tx)
}
