//! The JavaScript bridge keeps WebViews apart: a renderer that hosts only view A's pages
//! (so it knows only A's key) cannot reach view B's objects, whatever view id it sends.
//!
//! The renderers are faked here: a real page cannot choose the view id its calls carry, and
//! making Chromium's renderer misbehave would take an exploit. The fake ones speak the real
//! protocol through the real `Client`, over the real sockets, to the real `Server`, which is
//! what a compromised renderer would do.

use std::os::fd::AsFd;

use webview::{
    bridge::{self, Client, Keys},
    protocol::{BridgeReply, BridgeRequest, JsValue},
};

fn call(view: u32) -> BridgeRequest {
    BridgeRequest::Call {
        view,
        object: "b".into(),
        method: "secret".into(),
        args: vec![],
    }
}

fn refused(reply: BridgeReply) -> bool {
    reply
        == BridgeReply::Error {
            message: "Not allowed".into(),
        }
}

fn context(view: u32, key: u128) -> BridgeRequest {
    BridgeRequest::Context {
        view,
        key,
        origin: "null".into(),
    }
}

#[test]
fn a_renderer_reaches_only_the_views_whose_key_it_holds() {
    let dir =
        std::env::temp_dir().join(format!("droiduin-bridge-isolation-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("bridge");
    let keys = Keys::default();
    let a = keys.issue(1).unwrap();
    let b = keys.issue(2).unwrap();
    assert_ne!(a, b);
    let server = bridge::Server::listen(&path, keys.clone()).unwrap();
    std::thread::spawn(move || {
        server.serve(|request| match request {
            BridgeRequest::Context { view, .. } => BridgeReply::Context {
                view,
                dom_storage: false,
                multiple_windows: false,
                objects: vec![webview::protocol::JsObject {
                    name: format!("object of {view}"),
                    methods: vec![],
                }],
                listeners: vec![],
            },
            BridgeRequest::Call { view, .. } => BridgeReply::Value {
                value: JsValue::String(format!("view {view}")),
            },
            BridgeRequest::Connect {} | BridgeRequest::PopupContext { .. } => {
                unreachable!("the server handles connections and popup resolution")
            }
        })
    });
    let broker = bridge::connect(&path).unwrap();
    let mut renderer_a = Client::open(broker.as_fd()).unwrap();
    let mut renderer_b = Client::open(broker.as_fd()).unwrap();

    // Before presenting a key, nothing is reachable, not even the renderer's own view.
    assert!(refused(renderer_a.call(&call(1)).unwrap()));
    // The right keys work, each on its own connection.
    assert!(matches!(
        renderer_a.call(&context(1, a)).unwrap(),
        BridgeReply::Context { .. }
    ));
    assert!(matches!(
        renderer_b.call(&context(2, b)).unwrap(),
        BridgeReply::Context { .. }
    ));
    assert_eq!(
        renderer_a.call(&call(1)).unwrap(),
        BridgeReply::Value {
            value: JsValue::String("view 1".into())
        }
    );

    // A forges B's view id: in a call, and in a context request with its own key or a guess.
    assert!(refused(renderer_a.call(&call(2)).unwrap()));
    for key in [a, 0, b ^ 1] {
        assert!(refused(renderer_a.call(&context(2, key)).unwrap()));
    }
    assert!(refused(renderer_a.call(&call(2)).unwrap()));
    // A fresh connection over the broker starts with nothing.
    let mut fresh = Client::open(broker.as_fd()).unwrap();
    assert!(refused(fresh.call(&call(1)).unwrap()));
    assert!(refused(fresh.call(&call(2)).unwrap()));
    // B still works; once B closes (its key revoked), its renderer loses it too.
    assert!(matches!(
        renderer_b.call(&call(2)).unwrap(),
        BridgeReply::Value { .. }
    ));
    keys.revoke(2);
    assert!(refused(renderer_b.call(&call(2)).unwrap()));
    assert!(refused(renderer_b.call(&context(2, b)).unwrap()));
    std::fs::remove_dir_all(&dir).unwrap();
}
