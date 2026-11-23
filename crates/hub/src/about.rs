//! The About page: the logo, the version, where Droiduin keeps its data, and whether the
//! prefix has the framework apps need.

use std::process::Command;

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window, div,
    prelude::FluentBuilder as _, px, size,
};
use gpui_component::{ActiveTheme as _, h_flex, label::Label, v_flex};

use prefix::Prefix;

use crate::{
    brand::{Logo, logo},
    paths,
};

pub struct AboutPage {
    version: SharedString,
    rows: Vec<(&'static str, String)>,
    /// Framework pieces (relative to the prefix) and whether each exists.
    framework: Vec<(&'static str, bool)>,
}

impl AboutPage {
    pub fn new(prefix: &Prefix) -> AboutPage {
        let root = &prefix.root;
        let droiduin = paths::droiduin();
        // Falls back to the hub's own version when the CLI is missing.
        let version = Command::new(&droiduin)
            .arg("--version")
            .output()
            .ok()
            .filter(|o| o.status.success())
            .and_then(|o| String::from_utf8(o.stdout).ok())
            .map(|v| v.trim().trim_start_matches("droiduin ").to_owned())
            .unwrap_or_else(|| env!("CARGO_PKG_VERSION").to_owned());
        let framework = [
            "system/framework/framework.jar",
            "system/framework/framework-res.apk",
            "system/framework/fonts",
        ]
        .map(|rel| (rel, root.join(rel).exists()))
        .to_vec();
        AboutPage {
            version: format!("Version {version}").into(),
            rows: vec![
                ("Data folder", root.display().to_string()),
                ("Command-line tool", droiduin.display().to_string()),
            ],
            framework,
        }
    }
}

impl Render for AboutPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let muted = cx.theme().muted_foreground;
        let missing: Vec<&str> = self
            .framework
            .iter()
            .filter(|(_, ok)| !ok)
            .map(|(rel, _)| *rel)
            .collect();
        v_flex()
            .size_full()
            .p_6()
            .gap_4()
            .items_center()
            .child(
                div()
                    .mt_4()
                    .child(logo(Logo::Vertical, size(px(160.), px(135.)), window, cx)),
            )
            .child(
                v_flex()
                    .items_center()
                    .gap_1()
                    .child(Label::new(self.version.clone()).text_color(muted))
                    .child(Label::new(
                        "Run Android apps on Linux as if they were Linux apps.",
                    )),
            )
            .child(
                v_flex()
                    .w_full()
                    .max_w(px(640.))
                    .gap_1()
                    .children(self.rows.iter().map(|(k, v)| {
                        h_flex()
                            .gap_2()
                            .child(div().w_40().flex_shrink_0().text_color(muted).child(*k))
                            .child(div().min_w_0().truncate().child(v.clone()))
                    }))
                    .child(
                        h_flex()
                            .gap_2()
                            .child(
                                div()
                                    .w_40()
                                    .flex_shrink_0()
                                    .text_color(muted)
                                    .child("Android framework"),
                            )
                            .child(if missing.is_empty() {
                                div().text_color(cx.theme().success).child("Installed")
                            } else {
                                div().text_color(cx.theme().danger).child("Missing")
                            }),
                    ),
            )
            .when(!missing.is_empty(), |d| {
                d.child(
                    v_flex()
                        .w_full()
                        .max_w(px(640.))
                        .gap_1()
                        .child(Label::new(
                            "Apps can't start without Droiduin's Android framework. Run \
                             install.sh from the Droiduin source again to reinstall it.",
                        ))
                        .child(
                            div()
                                .text_sm()
                                .text_color(muted)
                                .child(format!("Not found: {}", missing.join(", "))),
                        ),
                )
            })
            .child(
                div()
                    .text_sm()
                    .text_color(muted)
                    .child("Free software under the Apache License 2.0."),
            )
    }
}
