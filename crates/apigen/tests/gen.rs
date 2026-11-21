//! Generates stubs from three small signature files (a split package, an
//! identical duplicate class, a host JDK package), compiles them with
//! `javac`, checks that a stub constructor fails before its handwritten
//! superclass constructor runs, and runs `apigen check` on the compiled
//! handwritten class. Skipped when `javac` is not on PATH.

use std::path::Path;
use std::process::Command;

const API_BASE: &str = r#"// Signature format: 2.0
package a.base {

  public abstract class Hidden {
    method public abstract int size();
    field protected final int count;
  }

  public class Pair<F, S> {
    ctor public Pair(F, S);
    ctor public Pair(String, int...);
    method public static <A, B> a.base.Pair<A,B> create(A, B);
    field public final F first;
  }

  public class Outer {
    ctor public Outer();
  }

  public class Outer.Inner {
    ctor public Outer.Inner(int);
  }

  public class Outer.SubInner extends a.base.Outer.Inner {
    ctor public Outer.SubInner();
  }

  public enum Outer.Mode {
    enum_constant public static final a.base.Outer.Mode FAST;
    enum_constant @Deprecated public static final a.base.Outer.Mode SLOW;
  }

  @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) public static @interface Outer.Tag {
    method public abstract String name() default "";
    method public abstract int[] ids() default {};
  }

  public interface Listener extends java.util.EventListener {
    method public void on(@NonNull java.util.List<? extends java.lang.Number>, String...) throws java.io.IOException;
    method public default void off();
    method public default int count();
    method public static a.base.Listener none();
    field public static final String NAME = "l\"é";
    field public static final a.base.Listener NONE;
  }

  public class Handwritten {
    ctor public Handwritten(String);
  }

  public class Handwritten.Inner {
    ctor public Handwritten.Inner(int);
  }

}

package a.sub {

  public class HandSub extends a.base.Handwritten {
    ctor public HandSub();
  }

}
"#;

/// A second file: splits `a.sub` and repeats `a.sub.HandSub` identically.
const API_SUB: &str = r#"// Signature format: 2.0
package a.sub {

  public class HandSub extends a.base.Handwritten {
    ctor public HandSub();
  }

  public class Child extends a.base.Hidden {
    ctor public Child();
    method public int size();
    method public void parse(org.xmlpull.v1.XmlPullParser);
    field public static final long BIG = 1099511627776L; // 0x10000000000L
    field public static final float NAN = (0.0f/0.0f);
    field public static final double INF = (1.0/0.0);
    field public static final char K = 115; // 0x0073 's'
    field public static final byte B;
  }

  public class StringPair extends a.base.Pair<java.lang.String,java.lang.Integer> {
    ctor public StringPair();
  }

  public class Stream extends java.io.FilterInputStream {
    ctor public Stream(@IntRange(from=0) int) throws java.io.IOException;
  }

}
"#;

/// Host JDK classes, as libcore lists them: never generated, but they tell
/// `Stream` which constructor to chain to.
const API_HOST: &str = r#"// Signature format: 2.0
package java.io {

  public class FilterInputStream extends java.io.InputStream {
    ctor protected FilterInputStream(java.io.InputStream);
  }

}
"#;

/// Constructs a stub whose superclass is handwritten.
const PROBE: &str = r#"public class Probe {
    public static void main(String[] args) {
        try {
            new a.sub.HandSub();
        } catch (droiduin.NotImplemented e) {
            System.out.print(e.member());
        }
    }
}
"#;

#[test]
fn generated_stubs_compile() {
    if Command::new("javac").arg("-version").output().is_err() {
        eprintln!("javac not found; skipping");
        return;
    }
    let root = Path::new(env!("CARGO_TARGET_TMPDIR")).join("apigen-gen");
    let _ = std::fs::remove_dir_all(&root);
    let (src, gen_dir, classes) = (root.join("src"), root.join("gen"), root.join("classes"));
    std::fs::create_dir_all(src.join("a/base")).unwrap();
    std::fs::write(
        src.join("a/base/Handwritten.java"),
        "package a.base;\npublic class Handwritten {\n    \
         public Handwritten(String s) { System.out.print(\"super ran; \"); }\n    \
         public void extra() {}\n    \
         @droiduin.Internal public void internal() {}\n    \
         public class Inner {\n        public Inner(int i) {}\n    }\n}\n",
    )
    .unwrap();
    let mut apigen = Command::new(env!("CARGO_BIN_EXE_apigen"));
    apigen.arg("gen").arg(&src).arg(&gen_dir);
    for (name, text) in [
        ("base.txt", API_BASE),
        ("sub.txt", API_SUB),
        ("host.txt", API_HOST),
    ] {
        std::fs::write(root.join(name), text).unwrap();
        apigen.arg(root.join(name));
    }
    let out = apigen.output().unwrap();
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(
        out.status.success(),
        "{stdout}{}",
        String::from_utf8_lossy(&out.stderr)
    );
    assert!(
        stdout.contains("(1 handwritten skipped, 1 host JDK classes left out)"),
        "{stdout}"
    );
    assert!(stdout.contains("org.xmlpull.v1: 1 members"), "{stdout}");
    assert!(!gen_dir.join("a/base/Handwritten.java").exists());
    assert!(!gen_dir.join("java").exists());

    let child = std::fs::read_to_string(gen_dir.join("a/sub/Child.java")).unwrap();
    assert!(
        child.contains("throw new droiduin.NotImplemented(\"a.sub.Child#size()\");"),
        "{child}"
    );
    // A void default is a no-op; a non-void default still throws.
    let listener = std::fs::read_to_string(gen_dir.join("a/base/Listener.java")).unwrap();
    assert!(
        listener.contains("public default void off() {\n    }\n"),
        "{listener}"
    );
    assert!(
        listener.contains(
            "public default int count() {\n        \
             throw new droiduin.NotImplemented(\"a.base.Listener#count()\");"
        ),
        "{listener}"
    );
    let hidden = std::fs::read_to_string(gen_dir.join("a/base/Hidden.java")).unwrap();
    assert!(hidden.contains("protected Hidden() {"), "{hidden}");
    assert!(hidden.contains("public abstract int size();"), "{hidden}");
    let stream = std::fs::read_to_string(gen_dir.join("a/sub/Stream.java")).unwrap();
    assert!(
        stream.contains(
            "super(droiduin.NotImplemented.<java.io.InputStream>fail(\"a.sub.Stream#<init>(int)\"));"
        ),
        "{stream}"
    );
    let outer = std::fs::read_to_string(gen_dir.join("a/base/Outer.java")).unwrap();
    assert!(
        outer.contains(
            "super((int) droiduin.NotImplemented.fail(\"a.base.Outer.SubInner#<init>()\"));"
        ),
        "{outer}"
    );

    let not_impl = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../framework/src/droiduin/NotImplemented.java");
    let mut javac = Command::new("javac");
    javac.args([
        "--release",
        "21",
        "-encoding",
        "UTF-8",
        "-Werror",
        "-Xlint:all,-serial",
        "-d",
    ]);
    javac
        .arg(&classes)
        .arg(&not_impl)
        .arg(not_impl.with_file_name("Internal.java"))
        .arg(src.join("a/base/Handwritten.java"));
    for dir in ["a/base", "a/sub"] {
        for f in std::fs::read_dir(gen_dir.join(dir)).unwrap() {
            javac.arg(f.unwrap().path());
        }
    }
    let out = javac.output().unwrap();
    assert!(
        out.status.success(),
        "javac failed:\n{}",
        String::from_utf8_lossy(&out.stderr)
    );

    // The stub throws its own NotImplemented before Handwritten(String) runs.
    let probe = root.join("Probe.java");
    std::fs::write(&probe, PROBE).unwrap();
    let out = Command::new("java")
        .arg("-cp")
        .arg(&classes)
        .arg(&probe)
        .output()
        .unwrap();
    assert_eq!(
        String::from_utf8_lossy(&out.stdout),
        "a.sub.HandSub#<init>()",
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );

    // The inner class constructor's enclosing instance is not a parameter;
    // `extra()` is a warning, `internal()` is exempt.
    let mut check = Command::new(env!("CARGO_BIN_EXE_apigen"));
    check.arg("check").arg(&src).arg(&classes);
    for name in ["base.txt", "sub.txt", "host.txt"] {
        check.arg(root.join(name));
    }
    let out = check.output().unwrap();
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(
        out.status.success(),
        "{stdout}{}",
        String::from_utf8_lossy(&out.stderr)
    );
    assert!(
        stdout.starts_with(
            "  extra    a.base.Handwritten#extra()\n\
             apigen check: 1 handwritten classes, 2 types, 2 members (0 inherited): \
             0 missing, 0 mismatched, 1 extra (warning)"
        ),
        "{stdout}"
    );
}
