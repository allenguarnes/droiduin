//! dex2class: translate Dalvik bytecode (dex) to JVM class files.
//!
//! - [`dex`]: dex file parser and instruction decoder (input side).
//! - [`class`]: JVM class file writer and bytecode assembler (output side).
//! - [`translate`]: register type inference, then (later) dex-to-JVM instruction mapping.

pub mod class;
mod desc;
pub mod dex;
pub mod translate;

/// Version of the translator's output: bump it when translated classes change, so cached
/// translations are redone.
pub const TRANSLATOR_VERSION: u32 = 12;

use std::fmt;

/// Error for malformed input or unsupported constructs. The message names what and where.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Error(pub String);

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for Error {}

pub type Result<T> = std::result::Result<T, Error>;
