//! Natives of `droiduin.app.VulkanFeatures`: the Vulkan features the device reports
//! (`android.hardware.vulkan.level`, `.version`, `.compute`), from the host's GPUs that
//! present to the app's display, derived as Android's CTS checks a device's declarations
//! against its driver (`cts/tests/tests/graphics/src/android/graphics/cts/
//! VulkanFeaturesTest.java` @ android-15.0.0_r36):
//! - the device whose level, compute level and version are each at least the others' (the
//!   last such, as the test picks its "best device"); software (CPU) devices don't count,
//!   nor do devices below Vulkan 1.1, which Android requires;
//! - version: its API version as Android's feature files encode it (major and minor,
//!   patch 0);
//! - level 1 when it has ETC2 and ASTC LDR textures and the other features level 1 lists,
//!   else 0. The test gives a device without ETC2 no level at all, but desktop GPUs have
//!   none (the GLES drivers decode it in software): a device with Vulkan reports a level, as
//!   every Android device with Vulkan does, and apps that need ETC2 under Vulkan ask the
//!   format's properties;
//! - compute 0 with variable pointers and at least 16 storage buffers per stage, else none.
//!
//! Nothing is reported without a display or a device that presents to it (headless runs, a
//! compositor no GPU can present to): Android reports Vulkan only with its WSI, and apps
//! that see it pick Vulkan for their windows (Godot's Java side picks the renderer from the
//! features, its native side then insists on it). The probe takes an instance (~100 ms):
//! once per process, when the framework first asks. On NVIDIA's driver its instance is
//! kept, as `crate::ndk::shim::vulkan` keeps the app's (destroying one that enabled the
//! Wayland surface extension breaks every other one in the process).

use std::ffi::c_void;

use ash::{Entry, Instance, khr, vk};
use jni::{
    JNIEnv, NativeMethod,
    objects::JClass,
    sys::{jint, jintArray},
};
use wayland_client::Connection;

const CLASS: &str = "droiduin/app/VulkanFeatures";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[NativeMethod {
            name: "nProbe".into(),
            sig: "()[I".into(),
            fn_ptr: probe as *mut c_void,
        }],
    )
}

/// `{level, version, compute}` (compute -1: not reported), or null: no Vulkan reported.
extern "system" fn probe(env: JNIEnv, _: JClass) -> jintArray {
    let Some(f) = probe_host() else {
        return std::ptr::null_mut();
    };
    let values = [f.level, f.version as jint, f.compute.unwrap_or(-1)];
    let Ok(array) = env.new_int_array(values.len() as i32) else {
        return std::ptr::null_mut();
    };
    match env.set_int_array_region(&array, 0, &values) {
        Ok(()) => array.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// What a device reports (see the module docs).
#[derive(Debug, Clone, Copy, PartialEq)]
struct Features {
    level: i32,
    /// Android's encoding of the API version.
    version: u32,
    compute: Option<i32>,
}

/// What [`features`] reads of a device.
struct Device {
    api_version: u32,
    features: vk::PhysicalDeviceFeatures,
    variable_pointers: bool,
    storage_buffers: u32,
}

fn features(d: &Device) -> Features {
    let f = &d.features;
    let level_1 = [
        f.texture_compression_etc2,
        f.texture_compression_astc_ldr,
        f.full_draw_index_uint32,
        f.image_cube_array,
        f.independent_blend,
        f.geometry_shader,
        f.tessellation_shader,
        f.sample_rate_shading,
        f.fragment_stores_and_atomics,
        f.shader_image_gather_extended,
        f.shader_uniform_buffer_array_dynamic_indexing,
        f.shader_sampled_image_array_dynamic_indexing,
    ]
    .iter()
    .all(|&b| b != 0);
    let v = d.api_version;
    Features {
        level: i32::from(level_1),
        version: vk::make_api_version(0, vk::api_version_major(v), vk::api_version_minor(v), 0),
        compute: (d.variable_pointers && d.storage_buffers >= 16).then_some(0),
    }
}

/// The CTS's best device: the last one at least as good as the ones before in all three.
fn best(devices: impl IntoIterator<Item = Features>) -> Option<Features> {
    let mut best: Option<Features> = None;
    for f in devices {
        let at_least = |b: &Features| {
            f.level >= b.level
                && f.compute.unwrap_or(-1) >= b.compute.unwrap_or(-1)
                && f.version >= b.version
        };
        if best.as_ref().is_none_or(at_least) {
            best = Some(f);
        }
    }
    best
}

/// The host's answer, or `None` (see the module docs).
fn probe_host() -> Option<Features> {
    // The app's display connection, else one of the probe's own to the display the
    // environment names (an app asking before its first window).
    let own;
    let display = match super::egl::wayland_display() {
        0 => {
            own = Connection::connect_to_env().ok()?;
            own.backend().display_ptr().cast::<c_void>()
        }
        d => d as *mut c_void,
    };
    // SAFETY: loads the system Vulkan loader; its entry points follow the Vulkan ABI.
    let entry = unsafe { Entry::load() }.ok()?;
    let app = vk::ApplicationInfo::default()
        .application_name(c"droiduin")
        .api_version(vk::API_VERSION_1_1);
    let exts = [
        khr::surface::NAME.as_ptr(),
        khr::wayland_surface::NAME.as_ptr(),
    ];
    let info = vk::InstanceCreateInfo::default()
        .application_info(&app)
        .enabled_extension_names(&exts);
    // SAFETY: valid create info.
    let instance = unsafe { entry.create_instance(&info, None) }.ok()?;
    // SAFETY: `display` is a live `wl_display` (the app's, or `own`, alive until return).
    let (found, nvidia) = unsafe { devices(&entry, &instance, display) };
    if !nvidia {
        // SAFETY: the instance has no children and nothing else uses it.
        unsafe { instance.destroy_instance(None) };
    }
    best(found.iter().map(features))
}

/// The devices of `instance` that count (see the module docs), and whether one is NVIDIA's.
///
/// # Safety
/// `display` is a live `wl_display`.
unsafe fn devices(entry: &Entry, instance: &Instance, display: *mut c_void) -> (Vec<Device>, bool) {
    let wayland = khr::wayland_surface::Instance::new(entry, instance);
    // SAFETY (whole body): handles come from `instance`; `display` is live per the contract.
    let Ok(all) = (unsafe { instance.enumerate_physical_devices() }) else {
        return (Vec::new(), false);
    };
    let mut found = Vec::new();
    let mut nvidia = false;
    for pd in all {
        let props = unsafe { instance.get_physical_device_properties(pd) };
        nvidia |= props.vendor_id == crate::ndk::shim::vulkan::NVIDIA;
        if props.device_type == vk::PhysicalDeviceType::CPU
            || props.api_version < vk::API_VERSION_1_1
        {
            continue;
        }
        let families = unsafe { instance.get_physical_device_queue_family_properties(pd) };
        let presents = (0..families.len() as u32).any(|i| {
            families[i as usize]
                .queue_flags
                .contains(vk::QueueFlags::GRAPHICS)
                && unsafe {
                    wayland.get_physical_device_wayland_presentation_support(
                        pd,
                        i,
                        &mut *display.cast::<vk::wl_display>(),
                    )
                }
        });
        if !presents {
            continue;
        }
        let mut pointers = vk::PhysicalDeviceVariablePointersFeatures::default();
        let mut features = vk::PhysicalDeviceFeatures2::default().push_next(&mut pointers);
        unsafe { instance.get_physical_device_features2(pd, &mut features) };
        let features = features.features;
        found.push(Device {
            api_version: props.api_version,
            features,
            variable_pointers: pointers.variable_pointers != 0,
            storage_buffers: props.limits.max_per_stage_descriptor_storage_buffers,
        });
    }
    (found, nvidia)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn device(api_version: u32, level_1: bool, pointers: bool, buffers: u32) -> Device {
        let on = vk::Bool32::from(level_1);
        let features = vk::PhysicalDeviceFeatures {
            texture_compression_etc2: on,
            texture_compression_astc_ldr: on,
            full_draw_index_uint32: 1,
            image_cube_array: 1,
            independent_blend: 1,
            geometry_shader: 1,
            tessellation_shader: 1,
            sample_rate_shading: 1,
            fragment_stores_and_atomics: 1,
            shader_image_gather_extended: 1,
            shader_uniform_buffer_array_dynamic_indexing: 1,
            shader_sampled_image_array_dynamic_indexing: 1,
            ..Default::default()
        };
        Device {
            api_version,
            features,
            variable_pointers: pointers,
            storage_buffers: buffers,
        }
    }

    #[test]
    fn a_desktop_gpu_without_etc2_is_level_0() {
        let f = features(&device(
            vk::make_api_version(0, 1, 4, 354),
            false,
            true,
            1 << 20,
        ));
        // Android's VULKAN_1_4 (patch 0), compute 0.
        assert_eq!(
            f,
            Features {
                level: 0,
                version: 0x0040_4000,
                compute: Some(0)
            }
        );
    }

    #[test]
    fn level_1_and_compute_need_their_features() {
        let f = features(&device(vk::make_api_version(0, 1, 3, 2), true, false, 64));
        assert_eq!((f.level, f.version, f.compute), (1, 0x0040_3000, None));
        let f = features(&device(vk::API_VERSION_1_1, true, true, 8));
        assert_eq!(f.compute, None);
    }

    #[test]
    fn the_best_device_dominates_the_others() {
        let low = Features {
            level: 1,
            version: 0x0040_1000,
            compute: None,
        };
        let high = Features {
            level: 1,
            version: 0x0040_3000,
            compute: Some(0),
        };
        assert_eq!(best([low, high]), Some(high));
        // A later device better in one way but worse in another doesn't replace it.
        let other = Features {
            level: 0,
            version: 0x0040_4000,
            compute: Some(0),
        };
        assert_eq!(best([high, other]), Some(high));
        assert_eq!(best([]), None);
    }
}
