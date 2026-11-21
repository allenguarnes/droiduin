//! End-to-end tests for the class writer: build classes in memory, then load and
//! run them on the host JVM with verification, and parse them with `javap`.

mod common;

use std::path::{Path, PathBuf};
use std::process::Command;

use common::run_java;
use dex2class::class::{
    Annotation, ArithOp, BootstrapArg, ClassFile, CodeBuilder, Cond, Constant, ElementValue,
    EnclosingMethod, Field, HandleKind, InnerClass, JStr, JType, Method, MethodHandle, VType,
    access,
};

const OUT: &str = "Ljava/io/PrintStream;";

fn test_dir(name: &str) -> PathBuf {
    let d = Path::new(env!("CARGO_TARGET_TMPDIR"))
        .join("class_writer")
        .join(name);
    let _ = std::fs::remove_dir_all(&d);
    std::fs::create_dir_all(&d).unwrap();
    d
}

/// Write the class, check `javap -v -p` parses it cleanly, and return javap's output.
fn write(dir: &Path, cf: &ClassFile) -> String {
    let bytes = cf.to_bytes().unwrap();
    std::fs::write(dir.join(format!("{}.class", cf.this_class)), bytes).unwrap();
    let out = Command::new("javap")
        .args(["-v", "-p", "-cp"])
        .arg(dir)
        .arg(&cf.this_class)
        .output()
        .expect("javap on PATH");
    let stdout = String::from_utf8_lossy(&out.stdout).into_owned();
    let stderr = String::from_utf8_lossy(&out.stderr);
    assert!(
        out.status.success() && stderr.trim().is_empty(),
        "javap {}: {stderr}\n{stdout}",
        cf.this_class
    );
    assert!(
        !stdout.contains("Error"),
        "javap {}:\n{stdout}",
        cf.this_class
    );
    stdout
}

fn javac(dir: &Path, name: &str, src: &str) {
    let src_dir = dir.join("src");
    std::fs::create_dir_all(&src_dir).unwrap();
    let file = src_dir.join(format!("{name}.java"));
    std::fs::write(&file, src).unwrap();
    let out = Command::new("javac")
        .arg("-cp")
        .arg(dir)
        .arg("-d")
        .arg(dir)
        .arg(&file)
        .output()
        .unwrap();
    assert!(
        out.status.success(),
        "javac: {}",
        String::from_utf8_lossy(&out.stderr)
    );
}

fn main_class(name: &str) -> ClassFile {
    ClassFile::new(
        access::PUBLIC | access::SUPER,
        name,
        Some("java/lang/Object"),
    )
}

/// A class at version 52, where methods need `StackMapTable` frames.
fn class52(access: u16, name: &str, super_class: &str) -> ClassFile {
    let mut cf = ClassFile::new(access, name, Some(super_class));
    cf.version = (52, 0);
    cf
}

fn main52(name: &str) -> ClassFile {
    class52(access::PUBLIC | access::SUPER, name, "java/lang/Object")
}

fn obj(name: &str) -> VType {
    VType::Object(name.into())
}

/// The `String[] args` local of `main`.
fn args() -> VType {
    obj("[Ljava/lang/String;")
}

fn add_method(
    cf: &mut ClassFile,
    access: u16,
    name: &str,
    desc: &str,
    max_locals: u16,
    body: impl FnOnce(&mut CodeBuilder),
) {
    let mut c = cf.code();
    body(&mut c);
    let mut m = Method::new(access, name, desc);
    m.code = Some(c.finish(max_locals).unwrap());
    cf.methods.push(m);
}

fn add_main(cf: &mut ClassFile, max_locals: u16, body: impl FnOnce(&mut CodeBuilder)) {
    let mut c = cf.code();
    body(&mut c);
    let code = c.finish(max_locals).unwrap();
    let mut m = Method::new(
        access::PUBLIC | access::STATIC,
        "main",
        "([Ljava/lang/String;)V",
    );
    m.code = Some(code);
    cf.methods.push(m);
}

fn print_str(c: &mut CodeBuilder, s: &str) {
    c.getstatic("java/lang/System", "out", OUT);
    c.ldc_str(s);
    c.invokevirtual("java/io/PrintStream", "println", "(Ljava/lang/String;)V");
}

/// Print the value on top of the stack, of the given descriptor (one slot).
fn print_top(c: &mut CodeBuilder, desc: &str) {
    c.getstatic("java/lang/System", "out", OUT);
    c.swap();
    c.invokevirtual("java/io/PrintStream", "println", &format!("({desc})V"));
}

/// Print a two-slot value on top of the stack.
fn print_top2(c: &mut CodeBuilder, desc: &str) {
    c.getstatic("java/lang/System", "out", OUT);
    c.dup_x2();
    c.pop();
    c.invokevirtual("java/io/PrintStream", "println", &format!("({desc})V"));
}

#[test]
fn hello_world() {
    let dir = test_dir("hello");
    let mut cf = main_class("Hello");
    cf.source_file = Some("Hello.java".into());
    add_main(&mut cf, 1, |c| {
        print_str(c, "Hello, world!");
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("major version: 49"));
    assert_eq!(run_java(&dir, "Hello"), "Hello, world!\n");
}

#[test]
fn loop_with_labels() {
    let dir = test_dir("loop");
    let mut cf = main52("Loop");
    add_main(&mut cf, 3, |c| {
        // sum = 0; for (i = 1; i <= 10; i++) sum += i; print(sum)
        let (top, end) = (c.new_label(), c.new_label());
        let locals = [args(), VType::Int, VType::Int];
        c.frame(top, &locals, &[]);
        c.frame(end, &locals, &[]);
        c.iconst(0);
        c.store(JType::Int, 1);
        c.iconst(1);
        c.store(JType::Int, 2);
        c.bind(top);
        c.load(JType::Int, 2);
        c.iconst(10);
        c.if_icmp(Cond::Gt, end);
        c.load(JType::Int, 1);
        c.load(JType::Int, 2);
        c.arith(ArithOp::Add, JType::Int);
        c.store(JType::Int, 1);
        c.iinc(2, 1);
        c.goto(top);
        c.bind(end);
        c.load(JType::Int, 1);
        print_top(c, "I");
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("major version: 52"));
    assert!(
        javap.contains("StackMapTable: number_of_entries = 2"),
        "{javap}"
    );
    assert!(javap.contains("/* full_frame */") && javap.contains("/* same */"));
    assert_eq!(run_java(&dir, "Loop"), "55\n");
}

#[test]
fn far_branches_use_goto_w() {
    let dir = test_dir("goto_w");
    let mut cf = main52("Far");
    let body = |c: &mut CodeBuilder, fallthrough_frame: bool| {
        let (top, next, end) = (c.new_label(), c.new_label(), c.new_label());
        let locals = [args(), VType::Int];
        c.frame(top, &locals, &[]);
        c.frame(end, &locals, &[]);
        if fallthrough_frame {
            c.frame(next, &locals, &[]);
        }
        c.iconst(0);
        c.store(JType::Int, 1);
        c.bind(top);
        c.load(JType::Int, 1);
        c.iconst(3);
        c.if_icmp(Cond::Ge, end); // forward, > 32 KB: inverted branch + goto_w
        c.bind(next);
        for _ in 0..40_000 {
            c.nop();
        }
        c.iinc(1, 1);
        c.goto(top); // backward, > 32 KB: goto_w
        c.bind(end);
        c.load(JType::Int, 1);
        print_top(c, "I");
        c.return_void();
    };
    let mut c = cf.code();
    body(&mut c, false);
    let err = c.finish(2).unwrap_err();
    assert!(err.0.contains("widened to goto_w"), "{err}");
    add_main(&mut cf, 2, |c| body(c, true));
    let javap = write(&dir, &cf);
    assert_eq!(javap.matches(": goto_w").count(), 2);
    assert!(javap.contains("if_icmplt"));
    assert_eq!(run_java(&dir, "Far"), "3\n");
}

/// `static int name(int)` mapping keys through a switch, preceded by `pad` nops
/// so the switch's alignment padding varies.
fn switch_method(cf: &mut ClassFile, name: &str, pad: usize, lookup: bool) {
    let mut c = cf.code();
    for _ in 0..pad {
        c.nop();
    }
    let dflt = c.new_label();
    let cases: Vec<_> = (0..4).map(|_| c.new_label()).collect();
    for l in cases.iter().chain([&dflt]) {
        c.frame(*l, &[VType::Int], &[]);
    }
    c.load(JType::Int, 0);
    if lookup {
        let keys = [70_000, -1000, 5, 0];
        let pairs: Vec<_> = keys.iter().copied().zip(cases.iter().copied()).collect();
        c.lookupswitch(&pairs, dflt);
    } else {
        c.tableswitch(-1, &cases, dflt);
    }
    for (i, l) in cases.iter().enumerate() {
        c.bind(*l);
        c.iconst(10 * (i as i32 + 1));
        c.return_value(JType::Int);
    }
    c.bind(dflt);
    c.iconst(99);
    c.return_value(JType::Int);
    let code = c.finish(1).unwrap();
    let mut m = Method::new(access::STATIC, name, "(I)I");
    m.code = Some(code);
    cf.methods.push(m);
}

#[test]
fn table_and_lookup_switch() {
    let dir = test_dir("switch");
    let mut cf = main52("Switch");
    let keys = [-2, -1, 0, 1, 2, 3, 5, -1000, 70_000];
    let mut expected = String::new();
    for pad in 0..4 {
        switch_method(&mut cf, &format!("t{pad}"), pad, false);
        switch_method(&mut cf, &format!("l{pad}"), pad, true);
    }
    add_main(&mut cf, 1, |c| {
        for pad in 0..4 {
            for (kind, map) in [
                ("t", [99, 10, 20, 30, 40, 99, 99, 99, 99]),
                ("l", [99, 99, 40, 99, 99, 99, 30, 20, 10]),
            ] {
                for (k, v) in keys.iter().zip(map) {
                    c.iconst(*k);
                    c.invokestatic("Switch", &format!("{kind}{pad}"), "(I)I");
                    print_top(c, "I");
                    expected += &format!("{v}\n");
                }
            }
        }
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("tableswitch") && javap.contains("lookupswitch"));
    assert_eq!(run_java(&dir, "Switch"), expected);
}

#[test]
fn try_catch_and_catch_all() {
    let dir = test_dir("trycatch");
    let mut cf = main52("Try");
    add_main(&mut cf, 2, |c| {
        let (s1, e1, h1) = (c.new_label(), c.new_label(), c.new_label());
        let (s2, e2, h2, done) = (c.new_label(), c.new_label(), c.new_label(), c.new_label());
        c.frame(h1, &[args()], &[obj("java/lang/RuntimeException")]);
        c.frame(h2, &[args()], &[obj("java/lang/Throwable")]);
        c.frame(done, &[args()], &[]);
        c.try_catch(s1, e1, h1, Some("java/lang/RuntimeException"));
        c.try_catch(s2, e2, h2, None);
        // try { throw new RuntimeException("boom"); } catch (RuntimeException e) { print(e.getMessage()); }
        c.bind(s1);
        c.new_("java/lang/RuntimeException");
        c.dup();
        c.ldc_str("boom");
        c.invokespecial(
            "java/lang/RuntimeException",
            "<init>",
            "(Ljava/lang/String;)V",
        );
        c.athrow();
        c.bind(e1);
        c.bind(h1);
        c.invokevirtual("java/lang/Throwable", "getMessage", "()Ljava/lang/String;");
        print_top(c, "Ljava/lang/String;");
        // try { 1 / 0; } catch (any) { print("caught all"); }
        c.bind(s2);
        c.iconst(1);
        c.iconst(0);
        c.arith(ArithOp::Div, JType::Int);
        c.pop();
        c.bind(e2);
        c.goto(done);
        c.bind(h2);
        c.store(JType::Ref, 1);
        print_str(c, "caught all");
        c.bind(done);
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("Exception table:"));
    assert!(javap.contains("Class java/lang/RuntimeException") && javap.contains(" any"));
    assert_eq!(run_java(&dir, "Try"), "boom\ncaught all\n");
}

#[test]
fn long_double_and_wide_locals() {
    let dir = test_dir("wide");
    let mut cf = main52("Wide");
    add_main(&mut cf, 400, |c| {
        c.lconst(1_234_567_890_123);
        c.store(JType::Long, 1); // lstore_1
        c.dconst(2.5);
        c.store(JType::Double, 3); // dstore_3
        c.lconst(1);
        c.store(JType::Long, 300); // wide lstore
        c.dconst(-0.0);
        c.store(JType::Double, 350); // wide dstore
        c.iconst(7);
        c.store(JType::Int, 260);
        c.iinc(260, 1000); // wide iinc
        c.fconst(1.5);
        c.store(JType::Float, 270);

        c.load(JType::Long, 1);
        c.load(JType::Long, 300);
        c.arith(ArithOp::Add, JType::Long);
        print_top2(c, "J");
        c.load(JType::Double, 3);
        c.load(JType::Double, 350);
        c.arith(ArithOp::Mul, JType::Double);
        print_top2(c, "D");
        c.load(JType::Int, 260);
        print_top(c, "I");
        c.load(JType::Float, 270);
        c.convert(JType::Float, JType::Double);
        print_top2(c, "D");
        // A branch with every long/double local live: slot-indexed frame locals.
        let skip = c.new_label();
        let mut locals = vec![VType::Top; 352];
        locals[0] = args();
        locals[1] = VType::Long;
        locals[3] = VType::Double;
        locals[260] = VType::Int;
        locals[270] = VType::Float;
        locals[300] = VType::Long;
        locals[350] = VType::Double;
        c.frame(skip, &locals, &[]);
        c.load(JType::Long, 1);
        c.lconst(5);
        c.lcmp();
        c.if_zero(Cond::Le, skip);
        print_str(c, "gt");
        c.bind(skip);
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("lstore_1") && javap.contains("dstore_3"));
    assert!(
        javap.contains("lstore        300") || javap.contains("wide"),
        "{javap}"
    );
    assert_eq!(
        run_java(&dir, "Wide"),
        "1234567890124\n-0.0\n1007\n1.5\ngt\n"
    );
}

#[test]
fn many_constants_force_ldc_w() {
    let dir = test_dir("ldc_w");
    let mut cf = main_class("Many");
    let mut sum: i32 = 0;
    add_main(&mut cf, 1, |c| {
        c.iconst(0);
        for i in 0..300 {
            let v = 100_000 + i;
            sum = sum.wrapping_add(v);
            c.iconst(v);
            c.arith(ArithOp::Add, JType::Int);
        }
        print_top(c, "I");
        c.ldc_str("after many");
        print_top(c, "Ljava/lang/String;");
        c.fconst(0.25);
        print_top(c, "F");
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("ldc_w"), "expected ldc_w");
    assert!(javap.contains("ldc           #"), "expected short ldc too");
    assert_eq!(run_java(&dir, "Many"), format!("{sum}\nafter many\n0.25\n"));
}

#[test]
fn field_constant_values() {
    let dir = test_dir("constval");
    let mut cf = main_class("Consts");
    let sf = access::PUBLIC | access::STATIC | access::FINAL;
    for (name, desc, value) in [
        ("I", "I", Constant::Int(42)),
        ("J", "J", Constant::Long(-9_000_000_000)),
        ("F", "F", Constant::Float(3.5)),
        ("D", "D", Constant::Double(0.125)),
        ("S", "Ljava/lang/String;", Constant::String("const".into())),
    ] {
        let mut f = Field::new(sf, name, desc);
        f.constant_value = Some(value);
        cf.fields.push(f);
    }
    add_main(&mut cf, 1, |c| {
        for (name, desc) in [("I", "I"), ("F", "F"), ("S", "Ljava/lang/String;")] {
            c.getstatic("Consts", name, desc);
            print_top(c, desc);
        }
        for (name, desc) in [("J", "J"), ("D", "D")] {
            c.getstatic("Consts", name, desc);
            print_top2(c, desc);
        }
        c.return_void();
    });
    let javap = write(&dir, &cf);
    assert!(javap.contains("ConstantValue: int 42"), "{javap}");
    assert_eq!(
        run_java(&dir, "Consts"),
        "42\n3.5\nconst\n-9000000000\n0.125\n"
    );
}

fn anno(value: &str, num: Option<i32>) -> Annotation {
    let mut elements = vec![("value".to_string(), ElementValue::String(value.into()))];
    if let Some(n) = num {
        elements.push(("num".into(), ElementValue::Int(n)));
    }
    Annotation {
        type_desc: "LAnno;".into(),
        elements,
    }
}

#[test]
fn signatures_annotations_and_inner_classes() {
    let dir = test_dir("reflect");

    // @Retention(RUNTIME) public @interface Anno { String value() default "dflt"; int num() default 7; }
    let mut a = ClassFile::new(
        access::PUBLIC | access::INTERFACE | access::ABSTRACT | access::ANNOTATION,
        "Anno",
        Some("java/lang/Object"),
    );
    a.interfaces.push("java/lang/annotation/Annotation".into());
    a.visible_annotations.push(Annotation {
        type_desc: "Ljava/lang/annotation/Retention;".into(),
        elements: vec![(
            "value".into(),
            ElementValue::Enum {
                type_desc: "Ljava/lang/annotation/RetentionPolicy;".into(),
                name: "RUNTIME".into(),
            },
        )],
    });
    let mut value = Method::new(
        access::PUBLIC | access::ABSTRACT,
        "value",
        "()Ljava/lang/String;",
    );
    value.annotation_default = Some(ElementValue::String("dflt".into()));
    let mut num = Method::new(access::PUBLIC | access::ABSTRACT, "num", "()I");
    num.annotation_default = Some(ElementValue::Int(7));
    a.methods.extend([value, num]);

    let inner_entry = InnerClass {
        inner: "Sub$Inner".into(),
        outer: Some("Sub".into()),
        name: Some("Inner".into()),
        access: access::PUBLIC | access::STATIC,
    };
    let local_entry = InnerClass {
        inner: "Sub$1Local".into(),
        outer: None,
        name: Some("Local".into()),
        access: 0,
    };

    // public class Sub extends ArrayList<String>
    let mut sub = main_class("Sub");
    sub.super_class = Some("java/util/ArrayList".into());
    sub.signature = Some("Ljava/util/ArrayList<Ljava/lang/String;>;".into());
    sub.source_file = Some("Sub.java".into());
    sub.visible_annotations.push(anno("onclass", None));
    sub.invisible_annotations.push(anno("hidden", None));
    sub.inner_classes = vec![inner_entry.clone(), local_entry.clone()];
    let mut c = sub.code();
    c.load(JType::Ref, 0);
    c.invokespecial("java/util/ArrayList", "<init>", "()V");
    c.return_void();
    let mut init = Method::new(access::PUBLIC, "<init>", "()V");
    init.code = Some(c.finish(1).unwrap());
    let mut c = sub.code();
    c.return_void();
    let mut m = Method::new(access::PUBLIC, "m", "(I)V");
    m.code = Some(c.finish(2).unwrap());
    m.visible_parameter_annotations = vec![vec![anno("param", Some(3))]];
    let mut c = sub.code();
    c.aconst_null();
    c.return_value(JType::Ref);
    let mut get = Method::new(access::PUBLIC, "get", "()Ljava/util/List;");
    get.code = Some(c.finish(1).unwrap());
    get.signature = Some("()Ljava/util/List<Ljava/lang/String;>;".into());
    get.exceptions.push("java/io/IOException".into());
    sub.methods.extend([init, m, get]);

    let mut inner = main_class("Sub$Inner");
    inner.inner_classes = vec![inner_entry];
    let mut local = ClassFile::new(access::SUPER, "Sub$1Local", Some("java/lang/Object"));
    local.inner_classes = vec![local_entry];
    local.enclosing_method = Some(EnclosingMethod {
        class: "Sub".into(),
        method: Some(("m".into(), "(I)V".into())),
    });

    for cf in [&a, &sub, &inner, &local] {
        write(&dir, cf);
    }
    javac(
        &dir,
        "Driver",
        r#"
import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.util.Arrays;
public class Driver {
    public static void main(String[] args) throws Exception {
        Class<?> sub = Class.forName("Sub");
        @SuppressWarnings("unchecked")
        Class<? extends Annotation> anno = (Class<? extends Annotation>) Class.forName("Anno");
        Method value = anno.getMethod("value"), num = anno.getMethod("num");
        System.out.println(sub.getGenericSuperclass());
        Annotation a = sub.getAnnotation(anno);
        System.out.println(value.invoke(a) + " " + num.invoke(a) + " " + sub.getAnnotations().length);
        Annotation p = sub.getMethod("m", int.class).getParameterAnnotations()[0][0];
        System.out.println(value.invoke(p) + " " + num.invoke(p));
        Method get = sub.getMethod("get");
        System.out.println(get.getGenericReturnType());
        System.out.println(Arrays.toString(get.getExceptionTypes()));
        Class<?> inner = Class.forName("Sub$Inner");
        System.out.println(inner.getDeclaringClass().getName() + " " + inner.getSimpleName() + " "
            + Modifier.toString(inner.getModifiers()));
        Class<?> local = Class.forName("Sub$1Local");
        System.out.println(local.isLocalClass() + " " + local.getSimpleName() + " "
            + local.getEnclosingMethod());
        System.out.println(Arrays.toString(sub.getDeclaredClasses()));
    }
}
"#,
    );
    assert_eq!(
        run_java(&dir, "Driver"),
        "java.util.ArrayList<java.lang.String>\n\
         onclass 7 1\n\
         param 3\n\
         java.util.List<java.lang.String>\n\
         [class java.io.IOException]\n\
         Sub Inner public static\n\
         true Local public void Sub.m(int)\n\
         [class Sub$Inner]\n"
    );
}

#[test]
fn mutf8_string_constants() {
    let dir = test_dir("mutf8");
    let mut cf = main_class("Strs");
    let mut add = |name: &str, s: JStr| {
        let mut c = cf.code();
        c.ldc_str(s);
        c.return_value(JType::Ref);
        let mut m = Method::new(
            access::PUBLIC | access::STATIC,
            name,
            "()Ljava/lang/String;",
        );
        m.code = Some(c.finish(0).unwrap());
        cf.methods.push(m);
    };
    add("utf", "a\0b😀c".into());
    // Raw MUTF-8 as dex supplies it: a lone high surrogate U+D800, then 'x'.
    add("raw", JStr::from_mutf8(vec![0xED, 0xA0, 0x80, b'x']));
    write(&dir, &cf);
    javac(
        &dir,
        "StrDriver",
        r#"
public class StrDriver {
    static void dump(String s) {
        StringBuilder b = new StringBuilder().append(s.length());
        for (char ch : s.toCharArray()) b.append(' ').append(Integer.toHexString(ch));
        System.out.println(b);
    }
    public static void main(String[] args) {
        dump(Strs.utf());
        System.out.println(Strs.utf().equals("a\0b😀c"));
        dump(Strs.raw());
    }
}
"#,
    );
    assert_eq!(
        run_java(&dir, "StrDriver"),
        "6 61 0 62 d83d de00 63\ntrue\n2 d800 78\n"
    );
}

#[test]
fn uninitialized_values_in_frames() {
    let dir = test_dir("uninit");

    // class Ctor extends RuntimeException { Ctor(boolean b) { super(b ? "yes" : "no"); } }
    let mut ctor = class52(
        access::PUBLIC | access::SUPER,
        "Ctor",
        "java/lang/RuntimeException",
    );
    add_method(&mut ctor, access::PUBLIC, "<init>", "(Z)V", 2, |c| {
        let (no, join) = (c.new_label(), c.new_label());
        let locals = [VType::UninitializedThis, VType::Int];
        c.frame(no, &locals, &[VType::UninitializedThis]);
        c.frame(
            join,
            &locals,
            &[VType::UninitializedThis, obj("java/lang/String")],
        );
        c.load(JType::Ref, 0);
        c.load(JType::Int, 1);
        c.if_zero(Cond::Eq, no);
        c.ldc_str("yes");
        c.goto(join);
        c.bind(no);
        c.ldc_str("no");
        c.bind(join);
        c.invokespecial(
            "java/lang/RuntimeException",
            "<init>",
            "(Ljava/lang/String;)V",
        );
        c.return_void();
    });

    let mut cf = main52("Uninit");
    add_main(&mut cf, 1, |c| {
        // print(new StringBuilder(args.length == 0 ? "none" : "args").toString())
        let (new, other, join) = (c.new_label(), c.new_label(), c.new_label());
        let u = VType::Uninitialized(new);
        c.frame(other, &[args()], &[u.clone(), u.clone()]);
        c.frame(join, &[args()], &[u.clone(), u, obj("java/lang/String")]);
        c.bind(new);
        c.new_("java/lang/StringBuilder");
        c.dup();
        c.load(JType::Ref, 0);
        c.arraylength();
        c.if_zero(Cond::Eq, other);
        c.ldc_str("args");
        c.goto(join);
        c.bind(other);
        c.ldc_str("none");
        c.bind(join);
        c.invokespecial("java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V");
        c.invokevirtual(
            "java/lang/StringBuilder",
            "toString",
            "()Ljava/lang/String;",
        );
        print_top(c, "Ljava/lang/String;");

        c.new_("Ctor");
        c.dup();
        c.iconst(0);
        c.invokespecial("Ctor", "<init>", "(Z)V");
        c.invokevirtual("java/lang/Throwable", "getMessage", "()Ljava/lang/String;");
        print_top(c, "Ljava/lang/String;");
        c.return_void();
    });
    write(&dir, &ctor);
    let javap = write(&dir, &cf);
    assert!(javap.contains("uninitialized"), "{javap}");
    assert_eq!(run_java(&dir, "Uninit"), "none\nno\n");
}

#[test]
fn interface_calls_invokedynamic_and_handle_constants() {
    let dir = test_dir("dynamic");

    // interface Iface { private int p() { return 41; } default int d() { return p() + 1; }
    //                   static int s() { return 7; } }
    let mut iface = class52(
        access::PUBLIC | access::INTERFACE | access::ABSTRACT,
        "Iface",
        "java/lang/Object",
    );
    add_method(&mut iface, access::PRIVATE, "p", "()I", 1, |c| {
        c.iconst(41);
        c.return_value(JType::Int);
    });
    add_method(&mut iface, access::PUBLIC, "d", "()I", 1, |c| {
        c.load(JType::Ref, 0);
        c.invokespecial_interface("Iface", "p", "()I");
        c.iconst(1);
        c.arith(ArithOp::Add, JType::Int);
        c.return_value(JType::Int);
    });
    add_method(
        &mut iface,
        access::PUBLIC | access::STATIC,
        "s",
        "()I",
        0,
        |c| {
            c.iconst(7);
            c.return_value(JType::Int);
        },
    );
    let mut imp = main52("Impl");
    imp.interfaces.push("Iface".into());
    add_method(&mut imp, access::PUBLIC, "<init>", "()V", 1, |c| {
        c.load(JType::Ref, 0);
        c.invokespecial("java/lang/Object", "<init>", "()V");
        c.return_void();
    });

    let mut cf = main52("Dyn");
    let flags = access::PRIVATE | access::STATIC | access::SYNTHETIC;
    add_method(&mut cf, flags, "lambda$0", "()V", 0, |c| {
        print_str(c, "lambda");
        c.return_void();
    });
    let metafactory = MethodHandle {
        kind: HandleKind::InvokeStatic,
        owner: "java/lang/invoke/LambdaMetafactory".into(),
        name: "metafactory".into(),
        desc: "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;\
               Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;\
               Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)\
               Ljava/lang/invoke/CallSite;"
            .into(),
        interface: false,
    };
    let lambda_args = [
        BootstrapArg::MethodType("()V".into()),
        BootstrapArg::MethodHandle(MethodHandle {
            kind: HandleKind::InvokeStatic,
            owner: "Dyn".into(),
            name: "lambda$0".into(),
            desc: "()V".into(),
            interface: false,
        }),
        BootstrapArg::MethodType("()V".into()),
    ];
    add_main(&mut cf, 1, |c| {
        // Comparator.naturalOrder().compare("a", "b")
        c.invokestatic_interface(
            "java/util/Comparator",
            "naturalOrder",
            "()Ljava/util/Comparator;",
        );
        c.ldc_str("a");
        c.ldc_str("b");
        c.invokeinterface(
            "java/util/Comparator",
            "compare",
            "(Ljava/lang/Object;Ljava/lang/Object;)I",
        );
        print_top(c, "I");
        c.invokestatic_interface("Iface", "s", "()I");
        print_top(c, "I");
        c.new_("Impl");
        c.dup();
        c.invokespecial("Impl", "<init>", "()V");
        c.invokeinterface("Iface", "d", "()I");
        print_top(c, "I");
        // Two call sites sharing one bootstrap method.
        for _ in 0..2 {
            c.invokedynamic("run", "()Ljava/lang/Runnable;", &metafactory, &lambda_args);
            c.invokeinterface("java/lang/Runnable", "run", "()V");
        }
        c.ldc_method_type("(I)Ljava/lang/String;");
        print_top(c, "Ljava/lang/Object;");
        c.ldc_method_handle(
            HandleKind::InvokeStatic,
            "java/lang/Integer",
            "toString",
            "(I)Ljava/lang/String;",
            false,
        );
        c.iconst(42);
        c.invokevirtual(
            "java/lang/invoke/MethodHandle",
            "invokeExact",
            "(I)Ljava/lang/String;",
        );
        print_top(c, "Ljava/lang/String;");
        c.ldc_method_handle(
            HandleKind::InvokeStatic,
            "java/util/Comparator",
            "naturalOrder",
            "()Ljava/util/Comparator;",
            true,
        );
        c.invokevirtual(
            "java/lang/invoke/MethodHandle",
            "type",
            "()Ljava/lang/invoke/MethodType;",
        );
        print_top(c, "Ljava/lang/Object;");
        c.return_void();
    });
    write(&dir, &iface);
    write(&dir, &imp);
    let javap = write(&dir, &cf);
    assert!(javap.contains("InterfaceMethodref") && javap.contains("BootstrapMethods:"));
    assert!(
        javap.contains("#0:run") && !javap.contains("#1:"),
        "{javap}"
    );
    assert!(javap.contains("MethodHandle") && javap.contains("MethodType"));
    assert_eq!(
        run_java(&dir, "Dyn"),
        "-1\n7\n42\nlambda\nlambda\n(int)String\n42\n()Comparator\n"
    );
}

#[test]
fn missing_frames_are_errors() {
    let mut cf = main52("NoFrames");
    let mut c = cf.code();
    let l = c.new_label();
    c.goto(l);
    c.bind(l);
    c.return_void();
    let err = c.finish(1).unwrap_err();
    assert!(err.0.contains("branch target label 0"), "{err}");

    // Dead code after a return still needs a frame.
    let mut c = cf.code();
    c.return_void();
    c.return_void();
    let err = c.finish(1).unwrap_err();
    assert!(err.0.contains("unconditional transfer"), "{err}");

    let mut c = cf.code();
    let (s, e, h) = (c.new_label(), c.new_label(), c.new_label());
    c.try_catch(s, e, h, None);
    c.frame(h, &[args()], &[obj("java/lang/Throwable")]);
    c.bind(s);
    c.nop();
    c.bind(e);
    c.return_void();
    c.bind(h);
    c.athrow();
    assert!(c.finish(1).is_ok());
    let mut c = cf.code();
    let (s, e, h) = (c.new_label(), c.new_label(), c.new_label());
    c.try_catch(s, e, h, None);
    c.bind(s);
    c.nop();
    c.bind(e);
    c.return_void();
    c.bind(h);
    c.athrow();
    let err = c.finish(1).unwrap_err();
    assert!(err.0.contains("exception handler label 2"), "{err}");

    // The frame's stack must match the computed depth.
    let mut c = cf.code();
    let l = c.new_label();
    c.frame(l, &[], &[VType::Int]);
    c.goto(l);
    c.bind(l);
    c.return_void();
    let err = c.finish(1).unwrap_err();
    assert!(err.0.contains("stack depth is 0"), "{err}");

    // Code built for version 49 cannot go into a version 52 class.
    let mut old = main_class("Old");
    add_main(&mut old, 1, |c| c.return_void());
    old.version = (52, 0);
    assert!(old.to_bytes().unwrap_err().0.contains("without frames"));
}

#[test]
fn code_over_64k_is_rejected() {
    let mut cf = main_class("Huge");
    let mut c = cf.code();
    for _ in 0..70_000 {
        c.nop();
    }
    c.return_void();
    let err = c.finish(1).unwrap_err();
    assert!(err.0.contains("exceeds 65535"), "{err}");
}

#[test]
fn misuse_is_reported() {
    let mut cf = main_class("Bad");
    let mut c = cf.code();
    let l = c.new_label();
    c.goto(l);
    assert!(c.finish(0).unwrap_err().0.contains("never bound"));

    let mut c = cf.code();
    c.iconst(1);
    c.return_void();
    let err = c.finish(0);
    assert!(err.is_ok(), "leftover stack is legal");

    let mut c = cf.code();
    let l = c.new_label();
    c.iconst(1);
    c.if_zero(Cond::Eq, l);
    c.iconst(2);
    c.bind(l);
    c.return_void();
    assert!(c.finish(0).unwrap_err().0.contains("conflicts"));

    let mut c = cf.code();
    c.load(JType::Long, 3);
    c.return_void();
    assert!(c.finish(4).unwrap_err().0.contains("max_locals"));

    let mut c = cf.code();
    c.invokestatic("A", "b", "(X)V");
    assert!(c.finish(0).unwrap_err().0.contains("descriptor"));
}
