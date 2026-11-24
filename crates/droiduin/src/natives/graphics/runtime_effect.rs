//! AGSL runtime effects (`android.graphics.RuntimeShader`). AGSL is Skia's SkSL, so a source
//! compiles with `SkRuntimeEffect::MakeForShader` as in hwui. Each distinct source compiles
//! once into a process-wide table; shader records name an effect by its table index, so replay
//! never recompiles and a record stays valid however long its display list lives.

use std::collections::HashMap;
use std::ptr::null_mut;
use std::sync::{LazyLock, PoisonError, RwLock};

use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString};
use jni::sys::jobjectArray;
use skia_safe::RuntimeEffect;

use super::{IAE, throw};

struct Effect(RuntimeEffect);

// SAFETY: an SkRuntimeEffect is immutable once made and its refcount is atomic; Skia itself
// shares one effect across threads.
unsafe impl Send for Effect {}
unsafe impl Sync for Effect {}

#[derive(Default)]
struct Table {
    ids: HashMap<String, u32>,
    effects: Vec<Effect>,
}

// ponytail: effects are never freed; bounded by an app's distinct AGSL sources (string
// literals in practice). Refcount per RuntimeShader if an app generates sources at runtime.
static TABLE: LazyLock<RwLock<Table>> = LazyLock::new(RwLock::default);

/// The effect at table index `id`, or `None` for an index no compile returned.
pub(super) fn effect(id: i32) -> Option<RuntimeEffect> {
    let table = TABLE.read().unwrap_or_else(PoisonError::into_inner);
    let e = table.effects.get(usize::try_from(id).ok()?)?;
    Some(e.0.clone())
}

/// Table index of `sksl` compiled as a shader effect, compiling it on first use; `Err` is
/// Skia's compile error.
pub(super) fn compile(sksl: &str) -> Result<u32, String> {
    if let Some(&id) = TABLE
        .read()
        .unwrap_or_else(PoisonError::into_inner)
        .ids
        .get(sksl)
    {
        return Ok(id);
    }
    let effect = RuntimeEffect::make_for_shader(sksl, None)?;
    let mut table = TABLE.write().unwrap_or_else(PoisonError::into_inner);
    if let Some(&id) = table.ids.get(sksl) {
        return Ok(id);
    }
    let id = table.effects.len() as u32;
    table.effects.push(Effect(effect));
    table.ids.insert(sksl.to_owned(), id);
    Ok(id)
}

/// `RuntimeShader.nCompile(sksl)`: `{int[] info, String[] names}`. `info` is the effect id, the
/// uniform block size, the uniform count u and child count c, then per uniform its byte offset,
/// byte size and `SkRuntimeEffect::Uniform` flags, then per child its `ChildType`; `names` holds
/// the u uniform names then the c child names. Compile errors throw IllegalArgumentException
/// with Skia's message.
pub(super) extern "system" fn compile_shader<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    sksl: JString<'l>,
) -> jobjectArray {
    let Ok(src) = env.get_string(&sksl).map(String::from) else {
        return null_mut();
    };
    let id = match compile(&src) {
        Ok(id) => id,
        Err(msg) => {
            throw(&mut env, IAE, &msg);
            return null_mut();
        }
    };
    let Some(effect) = effect(id as i32) else {
        return null_mut();
    };
    describe(&mut env, id, &effect).unwrap_or(null_mut())
}

fn describe(
    env: &mut JNIEnv,
    id: u32,
    effect: &RuntimeEffect,
) -> jni::errors::Result<jobjectArray> {
    let (uniforms, children) = (effect.uniforms(), effect.children());
    let mut info = Vec::with_capacity(4 + 3 * uniforms.len() + children.len());
    info.extend([
        id as i32,
        effect.uniform_size() as i32,
        uniforms.len() as i32,
        children.len() as i32,
    ]);
    for u in uniforms {
        info.extend([
            u.offset() as i32,
            u.size_in_bytes() as i32,
            u.flags().bits() as i32,
        ]);
    }
    info.extend(children.iter().map(|c| c.ty() as i32));
    let ints = env.new_int_array(info.len() as i32)?;
    env.set_int_array_region(&ints, 0, &info)?;
    let names = env.new_object_array(
        (uniforms.len() + children.len()) as i32,
        "java/lang/String",
        JObject::null(),
    )?;
    let all = uniforms
        .iter()
        .map(|u| u.name())
        .chain(children.iter().map(|c| c.name()));
    for (i, name) in all.enumerate() {
        let s = env.new_string(name)?;
        env.set_object_array_element(&names, i as i32, &s)?;
    }
    let out = env.new_object_array(2, "java/lang/Object", JObject::null())?;
    env.set_object_array_element(&out, 0, &ints)?;
    env.set_object_array_element(&out, 1, &names)?;
    Ok(out.into_raw())
}
