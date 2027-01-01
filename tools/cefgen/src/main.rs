//! Generates `crates/webview/src/cef/sys.rs`, the Rust FFI bindings to CEF's C API
//! (`include/capi/*.h`) at one pinned Stable API version ([`API_VERSION`]), from a CEF binary
//! distribution. The output is committed: building Droiduin never needs CEF or libclang.
//!
//! Run it only to bump the API version or to bind more of the API:
//!
//! ```text
//! cargo run -p cefgen -- <cef_binary_*_linux64_minimal dir> crates/webview/src/cef/sys.rs
//! ```
//!
//! Only what the helper uses is bound: the structs in [`TYPES`] and the functions in
//! [`FUNCTIONS`] (loaded at run time with `libloading`, since `libcef.so` is a hub-managed
//! component). Every other CEF struct they mention becomes an opaque blob, used only behind
//! pointers. The header's API hash for the version is emitted next to the bindings; the
//! helper checks it against `cef_api_hash` before any other call.

use std::{collections::BTreeSet, fs, path::Path, process::ExitCode};

/// The Stable API version the bindings are generated for (`CEF_API_VERSION`, `XXXYY`).
const API_VERSION: u32 = 15800;

/// Headers (under `include/`) declaring what we bind.
const HEADERS: &[&str] = &[
    "include/cef_api_hash.h",
    "include/capi/cef_app_capi.h",
    "include/capi/cef_auth_callback_capi.h",
    "include/capi/cef_browser_capi.h",
    "include/capi/cef_client_capi.h",
    "include/capi/cef_context_menu_handler_capi.h",
    "include/capi/cef_cookie_capi.h",
    "include/capi/cef_devtools_message_observer_capi.h",
    "include/capi/cef_display_handler_capi.h",
    "include/capi/cef_find_handler_capi.h",
    "include/capi/cef_frame_capi.h",
    "include/capi/cef_jsdialog_handler_capi.h",
    "include/capi/cef_life_span_handler_capi.h",
    "include/capi/cef_load_handler_capi.h",
    "include/capi/cef_navigation_entry_capi.h",
    "include/capi/cef_permission_handler_capi.h",
    "include/capi/cef_process_message_capi.h",
    "include/capi/cef_render_process_handler_capi.h",
    "include/capi/cef_render_handler_capi.h",
    "include/capi/cef_request_capi.h",
    "include/capi/cef_request_context_capi.h",
    "include/capi/cef_request_handler_capi.h",
    "include/capi/cef_resource_handler_capi.h",
    "include/capi/cef_resource_request_handler_capi.h",
    "include/capi/cef_response_capi.h",
    "include/capi/cef_ssl_info_capi.h",
    "include/capi/cef_ssl_status_capi.h",
    "include/capi/cef_task_capi.h",
    "include/capi/cef_v8_capi.h",
    "include/capi/cef_values_capi.h",
    "include/capi/cef_x509_certificate_capi.h",
];

/// Structs bound with their full layout: the ones we implement (handlers, tasks) or call.
const TYPES: &[&str] = &[
    "cef_app_t",
    "cef_auth_callback_t",
    "cef_basetime_t",
    "cef_binary_value_t",
    "cef_base_ref_counted_t",
    "cef_browser_host_t",
    "cef_browser_settings_t",
    "cef_browser_t",
    "cef_callback_t",
    "cef_client_t",
    "cef_context_menu_handler_t",
    "cef_context_menu_params_t",
    "cef_cookie_manager_t",
    "cef_cookie_t",
    "cef_cookie_visitor_t",
    "cef_command_line_t",
    "cef_dev_tools_message_observer_t",
    "cef_event_flags_t",
    "cef_display_handler_t",
    "cef_find_handler_t",
    "cef_frame_t",
    "cef_gesture_input_event_t",
    "cef_jsdialog_callback_t",
    "cef_jsdialog_handler_t",
    "cef_key_event_t",
    "cef_life_span_handler_t",
    "cef_list_value_t",
    "cef_load_handler_t",
    "cef_main_args_t",
    "cef_media_access_callback_t",
    "cef_navigation_entry_t",
    "cef_navigation_entry_visitor_t",
    "cef_mouse_event_t",
    "cef_permission_handler_t",
    "cef_permission_prompt_callback_t",
    "cef_popup_features_t",
    "cef_post_data_element_t",
    "cef_post_data_t",
    "cef_preference_manager_t",
    "cef_process_message_t",
    "cef_rect_t",
    "cef_registration_t",
    "cef_render_handler_t",
    "cef_render_process_handler_t",
    "cef_request_context_t",
    "cef_request_handler_t",
    "cef_request_t",
    "cef_resource_handler_t",
    "cef_resource_read_callback_t",
    "cef_resource_request_handler_t",
    "cef_run_context_menu_callback_t",
    "cef_response_t",
    "cef_screen_info_t",
    "cef_set_cookie_callback_t",
    "cef_sslinfo_t",
    "cef_sslstatus_t",
    "cef_delete_cookies_callback_t",
    "cef_dictionary_value_t",
    "cef_completion_callback_t",
    "cef_settings_t",
    "cef_string_list_t",
    "cef_string_utf16_t",
    "cef_task_t",
    "cef_touch_event_t",
    "cef_v8_context_t",
    "cef_v8_handler_t",
    "cef_v8_value_t",
    "cef_wheel_input_event_t",
    "cef_window_info_t",
    "cef_x509_certificate_t",
];

/// Exported functions, loaded from `libcef.so` at run time.
const FUNCTIONS: &[&str] = &[
    "cef_api_hash",
    "cef_api_version",
    "cef_browser_host_create_browser",
    "cef_cookie_manager_get_global_manager",
    "cef_dictionary_value_create",
    "cef_execute_process",
    "cef_initialize",
    "cef_post_data_create",
    "cef_post_data_element_create",
    "cef_post_delayed_task",
    "cef_post_task",
    "cef_process_message_create",
    "cef_quit_message_loop",
    "cef_request_context_get_global_context",
    "cef_request_create",
    "cef_response_create",
    "cef_run_message_loop",
    "cef_shutdown",
    "cef_string_multimap_alloc",
    "cef_string_multimap_free",
    "cef_string_multimap_key",
    "cef_string_multimap_size",
    "cef_string_multimap_value",
    "cef_string_userfree_utf16_free",
    "cef_string_utf16_clear",
    "cef_string_utf16_set",
    "cef_v8_value_create_bool",
    "cef_v8_value_create_double",
    "cef_v8_value_create_function",
    "cef_v8_value_create_null",
    "cef_v8_value_create_object",
    "cef_v8_value_create_string",
    "cef_v8_value_create_undefined",
];

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [dist, out] = &args[..] else {
        eprintln!("usage: cefgen <cef binary distribution dir> <out.rs>");
        return ExitCode::from(2);
    };
    match generate(Path::new(dist), Path::new(out)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("cefgen: {e}");
            ExitCode::FAILURE
        }
    }
}

fn generate(dist: &Path, out: &Path) -> Result<(), String> {
    let read = |rel: &str| {
        fs::read_to_string(dist.join(rel)).map_err(|e| format!("{}: {e}", dist.join(rel).display()))
    };
    let versions = read("include/cef_api_versions.h")?;
    let hash = api_hash(&versions, API_VERSION)
        .ok_or_else(|| format!("no Linux API hash for version {API_VERSION}"))?;
    let cef_version = read("include/cef_version.h")?
        .lines()
        .find_map(|l| l.strip_prefix("#define CEF_VERSION \""))
        .and_then(|l| l.strip_suffix('"'))
        .ok_or("no CEF_VERSION in cef_version.h")?
        .to_owned();
    let license = license_header(&read("include/capi/cef_app_capi.h")?);

    // Every other struct the bound ones mention is opaque: they are only used by pointer.
    let mut opaque = BTreeSet::new();
    for dir in ["include/capi", "include/capi/views", "include/internal"] {
        let Ok(entries) = fs::read_dir(dist.join(dir)) else {
            continue;
        };
        for entry in entries.flatten() {
            let text = fs::read_to_string(entry.path()).unwrap_or_default();
            for name in struct_names(&text) {
                if !TYPES.contains(&name.as_str()) {
                    opaque.insert(name);
                }
            }
        }
    }

    let header: String = HEADERS
        .iter()
        .map(|h| format!("#include \"{h}\"\n"))
        .collect();
    let mut builder = bindgen::Builder::default()
        .header_contents("cef.h", &header)
        .clang_arg(format!("-I{}", dist.display()))
        .clang_arg(format!("-DCEF_API_VERSION={API_VERSION}"))
        .allowlist_recursively(true)
        .layout_tests(false)
        .derive_default(true)
        .derive_debug(false)
        .derive_copy(false)
        .generate_comments(false)
        .prepend_enum_name(false)
        .default_enum_style(bindgen::EnumVariation::Consts)
        .dynamic_library_name("Cef")
        .dynamic_link_require_all(true)
        .wrap_unsafe_ops(true);
    for t in TYPES {
        builder = builder.allowlist_type(t);
    }
    for f in FUNCTIONS {
        builder = builder.allowlist_function(f);
    }
    for o in &opaque {
        builder = builder.opaque_type(format!("_?{o}"));
    }
    let bindings = builder
        .generate()
        .map_err(|e| format!("bindgen: {e}"))?
        .to_string();

    let text = format!(
        "{license}\n\
         //! CEF C API bindings at Stable API version {API_VERSION}, generated by `tools/cefgen` from the\n\
         //! headers of CEF {cef_version}. Do not edit by hand.\n\
         //!\n\
         //! Regenerate (only for a deliberate API version bump, or to bind more of the API):\n\
         //!\n\
         //! ```text\n\
         //! cargo run -p cefgen -- <cef_binary_*_linux64_minimal dir> crates/webview/src/cef/sys.rs\n\
         //! ```\n\n\
         #![allow(non_camel_case_types, non_snake_case, non_upper_case_globals, dead_code)]\n\
         #![allow(clippy::all)]\n\n\
         /// The Stable API version these bindings were generated for.\n\
         pub const CEF_API_VERSION: i32 = {API_VERSION};\n\
         /// The headers' Linux API hash for [`CEF_API_VERSION`]; `cef_api_hash` must return it.\n\
         pub const CEF_API_HASH: &str = \"{hash}\";\n\n\
         {bindings}"
    );
    fs::write(out, text).map_err(|e| format!("{}: {e}", out.display()))?;
    eprintln!(
        "cefgen: wrote {} (API {API_VERSION}, hash {hash}, {} opaque structs)",
        out.display(),
        opaque.len()
    );
    Ok(())
}

/// The `OS_LINUX` hash of `version` in `cef_api_versions.h`.
fn api_hash(versions: &str, version: u32) -> Option<String> {
    let define = format!("#define CEF_API_HASH_{version} \"");
    let mut linux = false;
    for line in versions.lines() {
        let line = line.trim();
        if line.starts_with("#if") || line.starts_with("#elif") {
            linux = line.contains("OS_LINUX");
        } else if linux && let Some(rest) = line.strip_prefix(&define) {
            return rest.strip_suffix('"').map(str::to_owned);
        }
    }
    None
}

/// The leading `//` comment block of a CEF header up to the translator note: its license.
fn license_header(text: &str) -> String {
    let mut out = String::new();
    for line in text.lines() {
        if !line.starts_with("//") || line.starts_with("// -----") {
            break;
        }
        out.push_str(line);
        out.push('\n');
    }
    out
}

/// `X` of every `typedef struct _X {` in a header.
fn struct_names(text: &str) -> Vec<String> {
    text.lines()
        .filter_map(|l| l.trim().strip_prefix("typedef struct _"))
        .filter_map(|rest| rest.split([' ', '{']).next())
        .filter(|n| n.starts_with("cef_"))
        .map(str::to_owned)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_the_linux_hash_of_a_version() {
        let text = "#define CEF_API_VERSION_15800 15800\n#if defined(OS_WIN)\n\
                    #define CEF_API_HASH_15800 \"w\"\n#elif defined(OS_LINUX)\n\
                    #define CEF_API_HASH_15800 \"l\"\n#endif\n";
        assert_eq!(api_hash(text, 15800).as_deref(), Some("l"));
        assert_eq!(api_hash(text, 15600), None);
    }
}
