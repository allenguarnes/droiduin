//! The About page: versions, paths, and whether the prefix has the framework apps need.

use std::{path::PathBuf, process::Command};

use gpui::{
    Context, IntoElement, ParentElement as _, Render, SharedString, Styled as _, Window, div,
    prelude::FluentBuilder as _,
};
use gpui_component::{ActiveTheme as _, StyledExt as _, h_flex, label::Label, v_flex};

use crate::paths;

pub struct AboutPage {
    version: SharedString,
    rows: Vec<(&'static str, String)>,
    /// Framework pieces (relative to the prefix) and whether each exists.
    framework: Vec<(&'static str, bool)>,
}

impl AboutPage {
    pub fn new(root: PathBuf) -> AboutPage {
        let droiduin = paths::droiduin();
        // ponytail: the CLI has no --version yet; this falls back to the hub's version.
        let version = Command::new(&droiduin)
            .arg("--version")
            .output()
            .ok()
            .filter(|o| o.status.success())
            .and_then(|o| String::from_utf8(o.stdout).ok())
            .map(|v| v.trim().to_owned())
            .unwrap_or_else(|| format!("droiduin {}", env!("CARGO_PKG_VERSION")));
        let framework = [
            "system/framework/framework.jar",
            "system/framework/framework-res.apk",
            "system/framework/fonts",
        ]
        .map(|rel| (rel, root.join(rel).exists()))
        .to_vec();
        AboutPage {
            version: version.into(),
            rows: vec![
                ("Prefix", root.display().to_string()),
                (
                    "Packages",
                    paths::packages_list(&root).display().to_string(),
                ),
                (
                    "Settings",
                    settings::store_path(&root).display().to_string(),
                ),
                ("CLI", droiduin.display().to_string()),
            ],
            framework,
        }
    }
}

impl Render for AboutPage {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let muted = cx.theme().muted_foreground;
        let missing = self.framework.iter().any(|(_, ok)| !ok);
        v_flex()
            .size_full()
            .p_6()
            .gap_4()
            .child(Label::new("Droiduin Hub").text_xl().font_semibold())
            .child(Label::new(self.version.clone()).text_color(muted))
            .child(v_flex().gap_1().children(self.rows.iter().map(|(k, v)| {
                h_flex()
                    .gap_2()
                    .child(div().w_24().flex_shrink_0().text_color(muted).child(*k))
                    .child(div().min_w_0().truncate().child(v.clone()))
            })))
            .child(Label::new("Framework").font_semibold())
            .child(
                v_flex()
                    .gap_1()
                    .children(self.framework.iter().map(|(rel, ok)| {
                        div()
                            .text_color(if *ok {
                                cx.theme().success
                            } else {
                                cx.theme().danger
                            })
                            .child(format!("{} {rel}", if *ok { "✓" } else { "✗ missing:" }))
                    })),
            )
            .when(missing, |d| {
                d.child(Label::new(
                    "Apps cannot run without the framework. Install it with `droiduin setup` \
                     (coming soon); until then build it with framework/build.sh and copy \
                     target/framework into the prefix's system/framework.",
                ))
            })
    }
}
