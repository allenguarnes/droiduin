//! Generates stubs from a small signature snippet and compiles them with
//! `javac`. Skipped when `javac` is not on PATH.

use std::path::Path;
use std::process::Command;

const API: &str = r#"// Signature format: 2.0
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
    method public static a.base.Listener none();
    field public static final String NAME = "l\"é";
    field public static final a.base.Listener NONE;
  }

  public final class Handwritten {
    ctor public Handwritten();
  }

}

package a.sub {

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
        "package a.base;\npublic final class Handwritten {}\n",
    )
    .unwrap();
    let api = root.join("current.txt");
    std::fs::write(&api, API).unwrap();

    let out = Command::new(env!("CARGO_BIN_EXE_apigen"))
        .args([
            "gen".as_ref(),
            api.as_os_str(),
            src.as_os_str(),
            gen_dir.as_os_str(),
        ])
        .output()
        .unwrap();
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(
        out.status.success(),
        "{stdout}{}",
        String::from_utf8_lossy(&out.stderr)
    );
    assert!(stdout.contains("(1 handwritten skipped)"), "{stdout}");
    assert!(stdout.contains("org.xmlpull.v1: 1 members"), "{stdout}");
    assert!(!gen_dir.join("a/base/Handwritten.java").exists());

    let child = std::fs::read_to_string(gen_dir.join("a/sub/Child.java")).unwrap();
    assert!(
        child.contains("throw new droiduin.NotImplemented(\"a.sub.Child#size()\");"),
        "{child}"
    );
    let hidden = std::fs::read_to_string(gen_dir.join("a/base/Hidden.java")).unwrap();
    assert!(hidden.contains("protected Hidden() {"), "{hidden}");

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
        .arg(not_impl)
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
}
