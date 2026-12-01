//! A long page's table of contents: its sections, listed under the page in the sidebar
//! while it shows. A click scrolls the page to that section; the section in view is the one
//! highlighted.
//!
//! The page scrolls with the [`Toc`]'s handle ([`Toc::scroll`]) and wraps each section in
//! [`Toc::section`], which measures where the section is drawn (a canvas over it, as the
//! Components page reveals an entry). The section in view is the last one whose top has
//! passed a quarter of the way down the page, or the last when the page is scrolled to its
//! end; right after a jump, the section jumped to, until the page scrolls. When the section
//! in view changes from the one the sidebar shows, the window draws again.

use std::{cell::RefCell, rc::Rc};

use gpui::{
    IntoElement, ParentElement as _, Pixels, ScrollHandle, Styled as _, Window, canvas, div, point,
    px,
};

/// Space left above a section scrolled to.
const ABOVE: Pixels = px(16.);

pub struct Toc {
    titles: &'static [&'static str],
    scroll: ScrollHandle,
    state: Rc<RefCell<State>>,
}

#[derive(Default)]
struct State {
    /// Each section's top, in the scrolled content; `None` until drawn.
    tops: Vec<Option<Pixels>>,
    /// The section the sidebar last showed in view.
    shown: usize,
    /// The section jumped to, and the scroll offset the jump set.
    jumped: Option<(usize, Pixels)>,
}

impl Toc {
    /// The sections' titles as the sidebar shows them, in page order.
    pub fn new(titles: &'static [&'static str]) -> Toc {
        Toc {
            titles,
            scroll: ScrollHandle::new(),
            state: Rc::new(RefCell::new(State {
                tops: vec![None; titles.len()],
                ..State::default()
            })),
        }
    }

    /// Replaces the sections' titles (a section hidden or shown again).
    pub fn set_titles(&mut self, titles: &'static [&'static str]) {
        if titles == self.titles {
            return;
        }
        self.titles = titles;
        let mut state = self.state.borrow_mut();
        state.tops.resize(titles.len(), None);
        state.shown = state.shown.min(titles.len().saturating_sub(1));
        state.jumped = None;
    }

    pub fn titles(&self) -> &'static [&'static str] {
        self.titles
    }

    /// The handle the page scrolls with.
    pub fn scroll(&self) -> &ScrollHandle {
        &self.scroll
    }

    /// The section in view, which the sidebar then shows.
    pub fn current(&self) -> usize {
        let mut state = self.state.borrow_mut();
        let current = in_view(&state, &self.scroll);
        state.shown = current;
        current
    }

    /// Scrolls the page to section `i`.
    pub fn jump(&self, i: usize, window: &mut Window) {
        let mut state = self.state.borrow_mut();
        let Some(top) = state.tops.get(i).copied().flatten() else {
            return;
        };
        let max = self.scroll.max_offset().y;
        let y = (ABOVE - top).min(px(0.)).max(-max);
        self.scroll.set_offset(point(self.scroll.offset().x, y));
        state.jumped = Some((i, y));
        eprintln!("hub: section {}", self.titles[i]);
        window.refresh();
    }

    /// Section `i` of the page, measured where it is drawn.
    pub fn section(&self, i: usize, content: impl IntoElement) -> gpui::Div {
        let (state, scroll) = (self.state.clone(), self.scroll.clone());
        div().relative().child(content).child(
            canvas(
                move |bounds, window, _| {
                    let viewport = scroll.bounds();
                    let mut state = state.borrow_mut();
                    let top = bounds.top() - viewport.top() - scroll.offset().y;
                    if let Some(slot) = state.tops.get_mut(i) {
                        *slot = Some(top);
                    }
                    if in_view(&state, &scroll) != state.shown {
                        window.refresh();
                    }
                },
                |_, _, _, _| {},
            )
            .absolute()
            .top_0()
            .left_0()
            .size_full(),
        )
    }
}

/// The section in view (see the module docs).
fn in_view(state: &State, scroll: &ScrollHandle) -> usize {
    let offset = scroll.offset().y;
    if let Some((i, y)) = state.jumped
        && y == offset
    {
        return i;
    }
    let max = scroll.max_offset().y;
    let scrolled = -offset;
    if max > px(0.) && scrolled >= max - px(1.) {
        return state.tops.len().saturating_sub(1);
    }
    let line = scrolled + scroll.bounds().size.height / 4.;
    state
        .tops
        .iter()
        .rposition(|top| top.is_some_and(|t| t <= line))
        .unwrap_or(0)
}
