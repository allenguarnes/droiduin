//! The About page: the logo, the version (`crate::VERSION`, the one `droiduin --version`
//! shows: `0.1.0`, or `0.1.0-<commit>` for a build from a git checkout), where Droiduin keeps
//! its data, and whether the prefix has the framework apps need.

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window, div, px,
    size,
};
use gpui_component::{tag::Tag, v_flex};

use prefix::Prefix;

use crate::{
    brand::{Logo, logo},
    paths,
    ui::{self, Card, Page, Row},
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
        let fw_dir = prefix.system_framework();
        let droiduin = paths::droiduin();
        let framework = [
            ("system/framework/framework.jar", "framework.jar"),
            ("system/framework/framework-res.apk", "framework-res.apk"),
            ("system/framework/fonts", "fonts"),
        ]
        .map(|(rel, name)| (rel, fw_dir.join(name).exists()))
        .to_vec();
        AboutPage {
            version: format!("Version {}", crate::VERSION).into(),
            rows: vec![
                ("Data folder", paths::tilde(root)),
                ("Command-line tool", paths::tilde(&droiduin)),
            ],
            framework,
        }
    }
}

impl Render for AboutPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let missing: Vec<&str> = self
            .framework
            .iter()
            .filter(|(_, ok)| !ok)
            .map(|(rel, _)| *rel)
            .collect();
        let framework = match missing.is_empty() {
            true => {
                Row::new("Android framework").control(Tag::success().outline().child("Installed"))
            }
            false => Row::new("Android framework")
                .description(format!(
                    "Apps can't start without Droiduin's Android framework. Install Droiduin \
                     again to restore it. Missing: {}",
                    missing.join(", ")
                ))
                .control(Tag::danger().outline().child("Missing")),
        };
        Page::new("about-page", "About")
            .child(
                v_flex()
                    .items_center()
                    .gap_3()
                    .child(logo(Logo::Vertical, size(px(160.), px(135.)), window, cx))
                    .child(
                        v_flex()
                            .items_center()
                            .gap_1()
                            .child(
                                div()
                                    .text_base()
                                    .child("Run Android apps on Linux as if they were Linux apps."),
                            )
                            .child(ui::muted(self.version.clone(), cx)),
                    ),
            )
            .child(
                Card::new()
                    .children(
                        self.rows
                            .iter()
                            .map(|(k, v)| Row::new(*k).description(v.clone())),
                    )
                    .child(framework),
            )
            .child(
                div()
                    .w_full()
                    .flex()
                    .justify_center()
                    .child(ui::muted("Free software under the Apache License 2.0.", cx)),
            )
    }
}
