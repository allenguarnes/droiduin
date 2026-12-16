//! apk: zero-copy parsers for Android's compiled resource formats.
//!
//! - [`StringPool`]: `ResStringPool` (UTF-8 and UTF-16, with style spans).
//! - [`Value`]: `Res_value` and its dimension/fraction encodings.
//! - [`XmlParser`]: binary XML (AXML) as an `XmlPullParser`-style cursor.
//! - [`ResourceTable`]: `resources.arsc` packages, lazily indexed, with lookup by
//!   id under a device [`Config`] and by name.
//! - [`Config`]: `ResTable_config`, including AOSP's best-match selection.
//! - [`signing`] and [`jar`]: the verified signer certificates of a signed APK (v3.1/v3/v2
//!   signature scheme block; v1 JAR signatures).
//!
//! Format reference: AOSP `frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h`.
//! Every parser borrows the caller's bytes and returns [`Error`] on malformed
//! input; none of them panic. The signature checks use `ring`, and our own DSA.

mod chunk;
mod config;
mod dsa;
pub mod jar;
pub mod signing;
mod string_pool;
mod table;
mod value;
mod xml;

use std::fmt;

pub use config::Config;
pub use string_pool::{PoolStr, Span, Spans, StringPool};
pub use table::{
    Bag, BagItem, Entry, EntryData, PackageInfo, ResolvedBag, ResolvedBagEntry, ResourceName,
    ResourceTable, TypeInfo,
};
pub use value::{Dimension, DimensionUnit, Fraction, FractionUnit, Typed, Value};
pub use xml::{Attribute, Event, XmlParser};

/// Malformed input: what was wrong and the byte offset where it was found.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Error {
    what: &'static str,
    offset: usize,
}

impl Error {
    pub(crate) const fn new(what: &'static str, offset: usize) -> Self {
        Error { what, offset }
    }

    /// Description of the problem.
    pub fn what(&self) -> &'static str {
        self.what
    }

    /// Byte offset in the input, as precise as the parser could tell.
    pub fn offset(&self) -> usize {
        self.offset
    }
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{} at offset {:#x}", self.what, self.offset)
    }
}

impl std::error::Error for Error {}

pub type Result<T> = std::result::Result<T, Error>;
