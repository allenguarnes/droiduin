//! Enums whose `values()` R8 renamed or removed still work with the reflection HotSpot
//! builds on that method: `Class.getEnumConstants`, `Enum.valueOf`, enum collections and
//! annotation elements.

mod common;

use std::path::Path;

use dex2class::translate::{App, NoClassInfo, Translator};

const CHECK: &str = r#"
import java.lang.reflect.Method;
import java.util.*;

public class Check {
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) throws Exception {
        Class event = Class.forName("Event");
        System.out.println(Arrays.toString(event.getEnumConstants()));
        System.out.println(Enum.valueOf(event, "ON_START"));
        Method steps = Class.forName("Observer").getMethod("steps");
        System.out.println(steps.getAnnotations()[0] + " " + steps.invoke(null));
        EnumMap map = new EnumMap(event);
        map.put(Enum.valueOf(event, "ON_START"), 1);
        System.out.println(map + " " + EnumSet.allOf(event));
        Method values = event.getMethod("values");
        System.out.println(values.isSynthetic() + " " + (values.invoke(null) != values.invoke(null)));
        System.out.println(Class.forName("Empty").getEnumConstants().length);
        Class kept = Class.forName("Kept");
        System.out.println(Arrays.toString(kept.getEnumConstants())
                + " " + kept.getMethod("values").isSynthetic());
    }
}
"#;

#[test]
fn enums_without_values_keep_their_constants() {
    let (_, dex) = common::fixture("r8enum.dex");
    let dir = Path::new(env!("CARGO_TARGET_TMPDIR")).join("enum_values");
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let dexes = [dex];
    let app = App::new(&dexes, &NoClassInfo);
    let t = Translator::new(&app, 0);
    for i in 0..dexes[0].classes.len() {
        let (name, bytes) = t.translate_class(i).unwrap();
        std::fs::write(dir.join(format!("{name}.class")), bytes).unwrap();
    }
    let check = dir.join("Check.java");
    std::fs::write(&check, CHECK).unwrap();
    assert_eq!(
        common::run_java(&dir, check.to_str().unwrap()),
        "[ON_CREATE, ON_START, ON_RESUME, ON_ANY]\n\
         ON_START\n\
         @On(ON_START) 5\n\
         {ON_START=1} [ON_CREATE, ON_START, ON_RESUME, ON_ANY]\n\
         true true\n\
         0\n\
         [ONLY] false\n"
    );
}
