//! JVM class file writer and bytecode assembler.
//!
//! Format reference: JVM Specification (Java SE 21), chapter 4 "The class File Format",
//! and chapter 6 for instruction encodings.
//!
//! Required shape (the translator programs against this; refine names as needed):
//!
//! - `ClassFile` (version 49.0 by default, so no `StackMapTable` is needed): access,
//!   this/super/interfaces as internal names (`java/lang/Object`), fields, methods,
//!   and attributes: `SourceFile`, `Signature`, `InnerClasses`, `EnclosingMethod`,
//!   `RuntimeVisibleAnnotations` / `RuntimeInvisibleAnnotations`,
//!   `RuntimeVisibleParameterAnnotations`, `AnnotationDefault`, `Exceptions`,
//!   `ConstantValue`. `to_bytes()` builds the constant pool itself.
//! - Symbolic operands everywhere: callers pass strings and values, never
//!   constant-pool indices. String constants accept raw MUTF-8 bytes (from dex)
//!   as well as `&str`.
//! - `CodeBuilder`: labels (`new_label`, `bind`), instruction emission with symbolic
//!   operands, `try_catch(start, end, handler, Option<class>)`, and `finish(max_locals)`
//!   that resolves labels (switching to `goto_w` / inverted-branch + `goto_w` when an
//!   offset exceeds 16 bits), computes `max_stack` by stack-effect simulation, and
//!   rejects code over 65535 bytes with an `Error`.
//! - `ldc` picks `ldc` / `ldc_w` / `ldc2_w` automatically; loads/stores pick the
//!   short (`iload_0`) or `wide` forms automatically.
