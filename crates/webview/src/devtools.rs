//! The DevTools protocol messages the helper sends to a browser (through CEF's
//! `send_dev_tools_message`, in the browser process, so no renderer-side code is needed):
//! `Runtime.evaluate` for `evaluateJavascript`, overrides for settings that change after
//! creation (`Emulation`, `Page.setFontSizes`, `Page.setFontFamilies`), the app theme's color
//! scheme and algorithmic darkening, what makes a page see Android's WebView (the
//! user agent's client hints, no `window.chrome`, a touchscreen, in cross-site frames too
//! through auto-attached sessions), and what CEF's C API lacks: clearing the
//! cache, the session history and an origin's storage, freezing pages (`pauseTimers`), the
//! page scale (`zoomIn`/`zoomOut`), `Page.printToPDF` for printing, and the main frame's id
//! and same-document navigations (`Page.navigatedWithinDocument`). Plus the little JSON
//! this takes: string escaping, finding the evaluated value in a method result, and the
//! printed PDF's base64.

use webview::protocol::FontFamilies;

use crate::user_agent::ClientHints;

/// `Runtime.evaluate` of `script`, returning its value as JSON.
pub fn evaluate(id: i32, script: &str) -> String {
    let mut out = format!(
        "{{\"id\":{id},\"method\":\"Runtime.evaluate\",\"params\":{{\"returnByValue\":true,\"expression\":"
    );
    quote(script, &mut out);
    out.push_str("}}");
    out
}

pub fn set_script_execution_disabled(id: i32, disabled: bool) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Emulation.setScriptExecutionDisabled\",\"params\":{{\"value\":{disabled}}}}}"
    )
}

pub fn set_font_sizes(id: i32, standard: u32, fixed: u32) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Page.setFontSizes\",\"params\":{{\"fontSizes\":{{\"standard\":{standard},\"fixed\":{fixed}}}}}}}"
    )
}

/// The generic families' font family names (`WebSettings.set*FontFamily`).
pub fn set_font_families(id: i32, f: &FontFamilies) -> String {
    let mut out = format!(
        "{{\"id\":{id},\"method\":\"Page.setFontFamilies\",\"params\":{{\"fontFamilies\":{{"
    );
    for (i, (name, family)) in [
        ("standard", &f.standard),
        ("fixed", &f.fixed),
        ("serif", &f.serif),
        ("sansSerif", &f.sans_serif),
        ("cursive", &f.cursive),
        ("fantasy", &f.fantasy),
    ]
    .into_iter()
    .enumerate()
    {
        if i > 0 {
            out.push(',');
        }
        out.push('"');
        out.push_str(name);
        out.push_str("\":");
        quote(family, &mut out);
    }
    out.push_str("}}}");
    out
}

/// `prefers-color-scheme` as the app's theme decides on Android (`AwDarkMode`).
pub fn set_color_scheme(id: i32, dark: bool) -> String {
    let scheme = if dark { "dark" } else { "light" };
    format!(
        "{{\"id\":{id},\"method\":\"Emulation.setEmulatedMedia\",\"params\":{{\"features\":[{{\"name\":\"prefers-color-scheme\",\"value\":\"{scheme}\"}}]}}}}"
    )
}

/// Algorithmic darkening of the page (Blink's force dark, Android's `force_dark_mode_enabled`).
pub fn set_auto_dark_mode(id: i32, enabled: bool) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Emulation.setAutoDarkModeOverride\",\"params\":{{\"enabled\":{enabled}}}}}"
    )
}

pub fn clear_browser_cache(id: i32) -> String {
    format!("{{\"id\":{id},\"method\":\"Network.clearBrowserCache\"}}")
}

pub fn reset_navigation_history(id: i32) -> String {
    format!("{{\"id\":{id},\"method\":\"Page.resetNavigationHistory\"}}")
}

/// Freezes the page (timers, tasks, loading) or makes it active again.
pub fn set_lifecycle_state(id: i32, frozen: bool) -> String {
    let state = if frozen { "frozen" } else { "active" };
    format!(
        "{{\"id\":{id},\"method\":\"Page.setWebLifecycleState\",\"params\":{{\"state\":\"{state}\"}}}}"
    )
}

/// The page scale factor (pinch zoom), as `zoomBy` sets it.
pub fn set_page_scale_factor(id: i32, scale: f32) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Emulation.setPageScaleFactor\",\"params\":{{\"pageScaleFactor\":{scale}}}}}"
    )
}

/// What `WebStorage.deleteOrigin` deletes: the JavaScript storage APIs' data, not cookies.
const WEB_STORAGE_TYPES: &str =
    "file_systems,indexeddb,local_storage,websql,cache_storage,service_workers";

/// Deletes `origin`'s web storage ([`WEB_STORAGE_TYPES`]) from the profile.
pub fn clear_data_for_origin(id: i32, origin: &str) -> String {
    let mut out = format!(
        "{{\"id\":{id},\"method\":\"Storage.clearDataForOrigin\",\"params\":{{\"storageTypes\":\"{WEB_STORAGE_TYPES}\",\"origin\":"
    );
    quote(origin, &mut out);
    out.push_str("}}");
    out
}

/// A touchscreen, as every Android device's WebView has: touch events' feature detection
/// (`ontouchstart`, which game engines such as Cocos Creator need before they listen for
/// touches, ignoring mouse events under a mobile user agent), `navigator.maxTouchPoints`, and
/// the `pointer: coarse` and `hover: none` media features. Only what the page detects: input
/// stays as it is sent (a finger touches, a mouse is a mouse). Chromium on a desktop without
/// a touchscreen reports none of it. The touch points are what Chromium's Android
/// `TouchDevice.maxTouchPoints` reports for our devices, whose `PackageManager` declares
/// `android.hardware.touchscreen` without a multi-touch class: 1.
pub fn set_touch_screen(id: i32) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Emulation.setTouchEmulationEnabled\",\"params\":{{\"enabled\":true,\"maxTouchPoints\":1}}}}"
    )
}

/// The Page domain, without which scripts added for new documents run only in the current one.
pub fn enable_page(id: i32) -> String {
    format!("{{\"id\":{id},\"method\":\"Page.enable\"}}")
}

/// Removes `window.chrome` from every new document of the page's frames before its scripts
/// run (needs [`enable_page`]): Android's WebView has none, while Chrome's renderer adds
/// `app`, `csi` and `loadTimes` (after CEF's `OnContextCreated`, so the renderer cannot
/// remove it). Pages tell desktop Chrome by it.
pub fn remove_window_chrome(id: i32) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Page.addScriptToEvaluateOnNewDocument\",\"params\":{{\"source\":\"delete window.chrome\",\"runImmediately\":true}}}}"
    )
}

/// Attaches to the page's out-of-process frames and workers as they start, paused until
/// [`run_if_waiting`]: cross-site frames run in their own renderer, which the page's own
/// overrides (the user agent, [`remove_window_chrome`]) do not reach, so each gets them
/// before its document loads (`View::attached` in `browser`).
pub fn auto_attach(id: i32) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Target.setAutoAttach\",\"params\":{{\"autoAttach\":true,\"waitForDebuggerOnStart\":true,\"flatten\":true}}}}"
    )
}

/// Lets an attached target that waits for us start.
pub fn run_if_waiting(id: i32) -> String {
    format!("{{\"id\":{id},\"method\":\"Runtime.runIfWaitingForDebugger\"}}")
}

/// `message` sent to the attached target of DevTools session `session` instead of the page.
pub fn in_session(message: &str, session: &str) -> String {
    let mut out = String::from("{\"sessionId\":");
    quote(session, &mut out);
    out.push(',');
    out.push_str(message.strip_prefix('{').unwrap_or(message));
    out
}

/// The session id and whether the target is a frame, from `Target.attachedToTarget`'s
/// params.
pub fn attached_target(params: &str) -> Option<(String, bool)> {
    let b = params.as_bytes();
    let session = string_field(params, 0, "sessionId")?;
    let info = field(b, 0, "targetInfo")?;
    let kind = string_field(params, info.0, "type")?;
    Some((session, kind == "iframe"))
}

/// The session id from `Target.detachedFromTarget`'s params.
pub fn detached_session(params: &str) -> Option<String> {
    string_field(params, 0, "sessionId")
}

/// The page's own target, whose id is its main frame's DevTools id (see [`target_id`]).
pub fn get_target_info(id: i32) -> String {
    format!("{{\"id\":{id},\"method\":\"Target.getTargetInfo\"}}")
}

/// The target id from `Target.getTargetInfo`'s result.
pub fn target_id(result: &str) -> Option<String> {
    let info = field(result.as_bytes(), 0, "targetInfo")?;
    string_field(result, info.0, "targetId")
}

/// The frame id and new URL from `Page.navigatedWithinDocument`'s params.
pub fn navigated_within_document(params: &str) -> Option<(String, String)> {
    Some((
        string_field(params, 0, "frameId")?,
        string_field(params, 0, "url")?,
    ))
}

/// Member `name` of the object at `at`, a string without escapes (as ids and types are).
fn string_field(text: &str, at: usize, name: &str) -> Option<String> {
    let (start, end) = field(text.as_bytes(), at, name)?;
    let s = text.get(start + 1..end.checked_sub(1)?)?;
    (text.as_bytes()[start] == b'"' && !s.contains('\\')).then(|| s.to_owned())
}

/// The user agent, with Android's client hints for it (`user_agent`) when there are any.
pub fn set_user_agent(id: i32, user_agent: &str, hints: Option<&ClientHints>) -> String {
    let mut out = format!(
        "{{\"id\":{id},\"method\":\"Emulation.setUserAgentOverride\",\"params\":{{\"userAgent\":"
    );
    quote(user_agent, &mut out);
    if let Some(h) = hints {
        let list = |name: &str, list: &[(String, String)], out: &mut String| {
            out.push_str(&format!(",\"{name}\":["));
            for (i, (brand, version)) in list.iter().enumerate() {
                out.push_str(if i == 0 {
                    "{\"brand\":"
                } else {
                    ",{\"brand\":"
                });
                quote(brand, out);
                out.push_str(",\"version\":");
                quote(version, out);
                out.push('}');
            }
            out.push(']');
        };
        out.push_str(",\"userAgentMetadata\":{\"platform\":\"Android\",\"mobile\":true");
        out.push_str(",\"architecture\":\"\",\"bitness\":\"\",\"wow64\":false");
        list("brands", &h.brands, &mut out);
        if !h.full_versions.is_empty() {
            list("fullVersionList", &h.full_versions, &mut out);
            out.push_str(",\"formFactors\":[\"Mobile\"]");
        }
        for (name, value) in [
            ("fullVersion", &h.full_version),
            ("platformVersion", &h.platform_version),
            ("model", &h.model),
        ] {
            out.push_str(&format!(",\"{name}\":"));
            quote(value, &mut out);
        }
        out.push('}');
    }
    out.push_str("}}");
    out
}

/// `Page.printToPDF` on paper of `width` x `height` inches with margins `top`, `bottom`,
/// `left`, `right` (inches), at the page's own scale and without CSS page sizes, as Android's
/// WebView prints.
pub fn print_to_pdf(id: i32, [width, height, top, bottom, left, right]: [f32; 6]) -> String {
    format!(
        "{{\"id\":{id},\"method\":\"Page.printToPDF\",\"params\":{{\"paperWidth\":{width},\"paperHeight\":{height},\"marginTop\":{top},\"marginBottom\":{bottom},\"marginLeft\":{left},\"marginRight\":{right},\"preferCSSPageSize\":false}}}}"
    )
}

/// The PDF of a `Page.printToPDF` result (`{"data":"<base64>"}`).
pub fn printed_pdf(result: &str) -> Option<Vec<u8>> {
    let (start, end) = field(result.as_bytes(), 0, "data")?;
    base64(result.as_bytes().get(start + 1..end.checked_sub(1)?)?)
}

/// Decodes standard base64 (padded; as Chromium's JSON writes it, no escapes inside).
fn base64(text: &[u8]) -> Option<Vec<u8>> {
    let value = |c: u8| match c {
        b'A'..=b'Z' => Some(c - b'A'),
        b'a'..=b'z' => Some(c - b'a' + 26),
        b'0'..=b'9' => Some(c - b'0' + 52),
        b'+' => Some(62),
        b'/' => Some(63),
        _ => None,
    };
    let text = text
        .strip_suffix(b"==")
        .or_else(|| text.strip_suffix(b"="))
        .unwrap_or(text);
    let mut out = Vec::with_capacity(text.len() * 3 / 4);
    let (mut bits, mut n) = (0u32, 0);
    for &c in text {
        bits = bits << 6 | u32::from(value(c)?);
        n += 6;
        if n >= 8 {
            n -= 8;
            out.push((bits >> n) as u8);
        }
    }
    Some(out)
}

/// Appends `s` as a JSON string.
fn quote(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 || c == '\u{2028}' || c == '\u{2029}' => {
                out.push_str(&format!("\\u{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

/// The value of a `Runtime.evaluate` result (`{"result":{"type":..,"value":..}}`) as JSON
/// text, as `evaluateJavascript` reports it: `null` for `undefined`, an exception, or a value
/// that has no JSON form.
pub fn evaluated_value(result: &str) -> String {
    let b = result.as_bytes();
    let value = (|| {
        if field(b, 0, "exceptionDetails").is_some() {
            return None;
        }
        let inner = field(b, 0, "result")?;
        let (start, end) = field(b, inner.0, "value")?;
        Some(result[start..end].to_owned())
    })();
    value.unwrap_or_else(|| "null".to_owned())
}

/// The span of member `name`'s value in the object starting at `at`.
fn field(b: &[u8], at: usize, name: &str) -> Option<(usize, usize)> {
    let mut i = ws(b, at);
    if b.get(i) != Some(&b'{') {
        return None;
    }
    i += 1;
    loop {
        i = ws(b, i);
        match b.get(i)? {
            b'}' => return None,
            b',' => i += 1,
            b'"' => {
                let key_end = skip(b, i)?;
                let key = &b[i + 1..key_end - 1];
                i = ws(b, key_end);
                if b.get(i) != Some(&b':') {
                    return None;
                }
                let start = ws(b, i + 1);
                let end = skip(b, start)?;
                if key == name.as_bytes() {
                    return Some((start, end));
                }
                i = end;
            }
            _ => return None,
        }
    }
}

fn ws(b: &[u8], mut i: usize) -> usize {
    while matches!(b.get(i), Some(b' ' | b'\n' | b'\r' | b'\t')) {
        i += 1;
    }
    i
}

/// The end of the JSON value starting at `i`.
fn skip(b: &[u8], i: usize) -> Option<usize> {
    match *b.get(i)? {
        b'"' => {
            let mut j = i + 1;
            loop {
                match *b.get(j)? {
                    b'\\' => j += 2,
                    b'"' => return Some(j + 1),
                    _ => j += 1,
                }
            }
        }
        open @ (b'{' | b'[') => {
            let close = if open == b'{' { b'}' } else { b']' };
            let mut j = i + 1;
            loop {
                j = ws(b, j);
                match *b.get(j)? {
                    c if c == close => return Some(j + 1),
                    b',' | b':' => j += 1,
                    _ => j = skip(b, j)?,
                }
            }
        }
        _ => {
            let mut j = i;
            while matches!(b.get(j), Some(c) if !matches!(c, b',' | b'}' | b']' | b' ' | b'\n' | b'\r' | b'\t'))
            {
                j += 1;
            }
            (j > i).then_some(j)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evaluate_quotes_the_script() {
        assert_eq!(
            evaluate(3, "a(\"x\")\n"),
            r#"{"id":3,"method":"Runtime.evaluate","params":{"returnByValue":true,"expression":"a(\"x\")\n"}}"#
        );
    }

    #[test]
    fn method_messages() {
        assert_eq!(
            set_font_sizes(1, 16, 13),
            r#"{"id":1,"method":"Page.setFontSizes","params":{"fontSizes":{"standard":16,"fixed":13}}}"#
        );
        assert_eq!(
            set_font_families(1, &FontFamilies::default()),
            r#"{"id":1,"method":"Page.setFontFamilies","params":{"fontFamilies":{"standard":"sans-serif","fixed":"monospace","serif":"serif","sansSerif":"sans-serif","cursive":"cursive","fantasy":"fantasy"}}}"#
        );
        assert_eq!(
            set_color_scheme(2, true),
            r#"{"id":2,"method":"Emulation.setEmulatedMedia","params":{"features":[{"name":"prefers-color-scheme","value":"dark"}]}}"#
        );
        assert_eq!(
            set_auto_dark_mode(3, false),
            r#"{"id":3,"method":"Emulation.setAutoDarkModeOverride","params":{"enabled":false}}"#
        );
        assert_eq!(
            set_lifecycle_state(2, true),
            r#"{"id":2,"method":"Page.setWebLifecycleState","params":{"state":"frozen"}}"#
        );
        assert_eq!(
            reset_navigation_history(3),
            r#"{"id":3,"method":"Page.resetNavigationHistory"}"#
        );
        assert_eq!(
            remove_window_chrome(9),
            r#"{"id":9,"method":"Page.addScriptToEvaluateOnNewDocument","params":{"source":"delete window.chrome","runImmediately":true}}"#
        );
        assert_eq!(enable_page(10), r#"{"id":10,"method":"Page.enable"}"#);
        assert_eq!(
            set_touch_screen(11),
            r#"{"id":11,"method":"Emulation.setTouchEmulationEnabled","params":{"enabled":true,"maxTouchPoints":1}}"#
        );
        assert_eq!(
            clear_browser_cache(4),
            r#"{"id":4,"method":"Network.clearBrowserCache"}"#
        );
        assert_eq!(
            set_page_scale_factor(5, 1.5),
            r#"{"id":5,"method":"Emulation.setPageScaleFactor","params":{"pageScaleFactor":1.5}}"#
        );
        assert_eq!(
            clear_data_for_origin(6, "https://a.example"),
            r#"{"id":6,"method":"Storage.clearDataForOrigin","params":{"storageTypes":"file_systems,indexeddb,local_storage,websql,cache_storage,service_workers","origin":"https://a.example"}}"#
        );
    }

    #[test]
    fn user_agent_with_client_hints() {
        assert_eq!(
            set_user_agent(7, "UA", None),
            r#"{"id":7,"method":"Emulation.setUserAgentOverride","params":{"userAgent":"UA"}}"#
        );
        let ua = "Mozilla/5.0 (Linux; Android 15; P\"9; wv) AppleWebKit/537.36 (KHTML, like Gecko) \
                  Version/4.0 Chrome/158.0.1.2 Mobile Safari/537.36";
        let hints = crate::user_agent::client_hints(ua, "").unwrap();
        let json = set_user_agent(8, "UA", Some(&hints));
        assert_eq!(
            json,
            concat!(
                r#"{"id":8,"method":"Emulation.setUserAgentOverride","params":{"userAgent":"UA","#,
                r#""userAgentMetadata":{"platform":"Android","mobile":true,"architecture":"","#,
                r#""bitness":"","wow64":false,"brands":[{"brand":"Chromium","version":"158"},"#,
                r#"{"brand":"Not.A/Brand","version":"24"},{"brand":"Android WebView","version":"158"}],"#,
                r#""fullVersionList":[{"brand":"Chromium","version":"158.0.1.2"},"#,
                r#"{"brand":"Not.A/Brand","version":"24.0.0.0"},"#,
                r#"{"brand":"Android WebView","version":"158.0.1.2"}],"formFactors":["Mobile"],"#,
                r#""fullVersion":"158.0.1.2","platformVersion":"15.0.0","model":"P\"9"}}}"#
            )
        );
    }

    #[test]
    fn print_to_pdf_message_and_result() {
        assert_eq!(
            print_to_pdf(5, [8.5, 11.0, 0.25, 0.5, 0.0, 1.0]),
            r#"{"id":5,"method":"Page.printToPDF","params":{"paperWidth":8.5,"paperHeight":11,"marginTop":0.25,"marginBottom":0.5,"marginLeft":0,"marginRight":1,"preferCSSPageSize":false}}"#
        );
        assert_eq!(
            printed_pdf(r#"{"data":"JVBERi0xLjQK"}"#).as_deref(),
            Some(&b"%PDF-1.4\n"[..])
        );
        assert_eq!(
            printed_pdf(r#"{"data": "YQ=="}"#).as_deref(),
            Some(&b"a"[..])
        );
        assert_eq!(
            printed_pdf(r#"{"data":"YWI="}"#).as_deref(),
            Some(&b"ab"[..])
        );
        assert_eq!(printed_pdf(r#"{"data":"a!"}"#), None);
        assert_eq!(printed_pdf("{}"), None);
    }

    #[test]
    fn finds_the_evaluated_value() {
        assert_eq!(
            evaluated_value(r#"{"result":{"type":"number","value":2,"description":"2"}}"#),
            "2"
        );
        assert_eq!(
            evaluated_value(r#"{"result": {"type":"string", "value":"a\"}b"}}"#),
            r#""a\"}b""#
        );
        assert_eq!(
            evaluated_value(r#"{"result":{"type":"object","value":{"k":[1,{"x":null}]}}}"#),
            r#"{"k":[1,{"x":null}]}"#
        );
        assert_eq!(
            evaluated_value(r#"{"result":{"type":"undefined"}}"#),
            "null"
        );
        assert_eq!(
            evaluated_value(
                r#"{"result":{"type":"object","subtype":"error"},"exceptionDetails":{"text":"x"}}"#
            ),
            "null"
        );
        assert_eq!(evaluated_value("garbage"), "null");
    }

    #[test]
    fn attached_sessions() {
        let attached = r#"{"sessionId":"AB12","targetInfo":{"targetId":"T","type":"iframe","url":"https://x/"},"waitingForDebugger":true}"#;
        assert_eq!(attached_target(attached), Some(("AB12".into(), true)));
        let worker = r#"{"sessionId":"CD","targetInfo":{"type":"worker"}}"#;
        assert_eq!(attached_target(worker), Some(("CD".into(), false)));
        assert_eq!(attached_target("{}"), None);
        assert_eq!(
            detached_session(r#"{"sessionId":"AB12","targetId":"T"}"#),
            Some("AB12".into())
        );
        assert_eq!(
            in_session(&run_if_waiting(4), "AB12"),
            r#"{"sessionId":"AB12","id":4,"method":"Runtime.runIfWaitingForDebugger"}"#
        );
    }

    #[test]
    fn page_navigations() {
        let info =
            r#"{"targetInfo":{"targetId":"F1","type":"page","title":"t","url":"https://x/"}}"#;
        assert_eq!(target_id(info), Some("F1".into()));
        assert_eq!(
            get_target_info(7),
            r#"{"id":7,"method":"Target.getTargetInfo"}"#
        );
        let within = r#"{"frameId":"F1","url":"https://x/c#d","navigationType":"historyApi"}"#;
        assert_eq!(
            navigated_within_document(within),
            Some(("F1".into(), "https://x/c#d".into()))
        );
    }
}
