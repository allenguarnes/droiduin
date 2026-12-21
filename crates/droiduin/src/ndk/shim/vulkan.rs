//! `libvulkan` for native code: the host's Vulkan loader (`libvulkan.so.1`), with
//! Android's window system integration translated to Wayland's:
//! - `VK_KHR_android_surface` is listed as an instance extension when the host has
//!   `VK_KHR_wayland_surface`, and enabling it enables that instead.
//!   A headless process (an app's background process: a browser's GPU process, which draws into
//!   a window of another process) can't make such a surface, so there the extension is neither
//!   listed nor enabled, and apps turn to EGL, which draws into those windows.
//! - `vkCreateAndroidSurfaceKHR` on our `ANativeWindow` ([`super::window`]) makes a Wayland
//!   surface on its subsurface's `wl_surface` and our `wl_display` (no surface headless).
//! - Surface capabilities report the window's size as the current extent (Wayland leaves it
//!   undefined, Android apps size their swapchain from it), and a swapchain asking for
//!   `INHERIT` composite alpha gets `OPAQUE` when the surface does not support it.
//! - On NVIDIA's driver, `vkDestroyInstance` keeps an instance that enabled the Wayland surface
//!   extension: the driver loads `libwayland-client` for each such instance into one table
//!   shared by the whole process, and destroying any of them unloads it and clears that table
//!   (seen in 620.73.04). Every other Wayland Vulkan user, our renderer included, would then
//!   call through null pointers at its next present or swapchain teardown.
//!
//! Everything else is the host loader's; `vkGetInstanceProcAddr` returns ours for the
//! functions above. The `wl_surface` comes from the subsurface's `wl_egl_window` (its
//! `surface` member, `wayland-egl-backend.h` version 3), the one handle the display module
//! exposes.
//!
//! Spec references: Vulkan 1.3 (VK_KHR_android_surface, VK_KHR_wayland_surface,
//! VK_KHR_surface, VK_KHR_get_surface_capabilities2, VK_KHR_swapchain).

use std::{
    collections::{HashMap, HashSet},
    ffi::{CStr, c_char, c_void},
    ptr,
    sync::{Arc, LazyLock, Mutex},
};

use ash::vk;

use super::{SystemLib, host_symbol, platform, system_lib, window::window};
use crate::display::Subsurface;

const ANDROID_SURFACE: &CStr = c"VK_KHR_android_surface";
const WAYLAND_SURFACE: &CStr = c"VK_KHR_wayland_surface";
/// `WL_EGL_WINDOW_VERSION` of the `wl_egl_window` layout read here.
const WL_EGL_WINDOW_VERSION: isize = 3;

type GetInstanceProcAddr =
    unsafe extern "system" fn(vk::Instance, *const c_char) -> vk::PFN_vkVoidFunction;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"vkGetInstanceProcAddr" => get_instance_proc_addr as *const () as usize,
        b"vkCreateInstance" => create_instance as *const () as usize,
        b"vkDestroyInstance" => destroy_instance as *const () as usize,
        b"vkEnumerateInstanceExtensionProperties" => {
            enumerate_instance_extensions as *const () as usize
        }
        b"vkCreateAndroidSurfaceKHR" => create_android_surface as *const () as usize,
        b"vkDestroySurfaceKHR" => destroy_surface as *const () as usize,
        b"vkGetPhysicalDeviceSurfaceCapabilitiesKHR" => surface_capabilities as *const () as usize,
        b"vkGetPhysicalDeviceSurfaceCapabilities2KHR" => {
            surface_capabilities2 as *const () as usize
        }
        b"vkCreateSwapchainKHR" => create_swapchain as *const () as usize,
        _ => return None,
    })
}

/// Whether this process can present with Vulkan: it is connected to the compositor.
fn presents() -> bool {
    platform().is_some_and(|p| (p.wl_display)() != 0)
}

fn vulkan_lib() -> &'static SystemLib {
    system_lib("libvulkan.so").expect("libvulkan.so is a system library")
}

/// The host loader's exported function `name`, as type `F`.
fn host<F: Copy>(name: &CStr) -> Option<F> {
    let a = host_symbol(vulkan_lib(), name.to_bytes())?;
    // SAFETY: `F` is the C signature of the Vulkan function `name` (see the callers).
    Some(unsafe { std::mem::transmute_copy::<usize, F>(&a) })
}

/// The host's `name` for `instance`, as type `F`.
fn instance_fn<F: Copy>(instance: vk::Instance, name: &CStr) -> Option<F> {
    let gipa: GetInstanceProcAddr = host(c"vkGetInstanceProcAddr")?;
    // SAFETY: a NUL-terminated name; the instance is the app's.
    let f = unsafe { gipa(instance, name.as_ptr()) }?;
    // SAFETY: as in `host`.
    Some(unsafe { std::mem::transmute_copy::<unsafe extern "system" fn(), F>(&f) })
}

/// Our Wayland surfaces made for Android windows, by handle: their subsurfaces.
static SURFACES: LazyLock<Mutex<HashMap<vk::SurfaceKHR, Arc<Subsurface>>>> =
    LazyLock::new(Mutex::default);

fn surfaces() -> std::sync::MutexGuard<'static, HashMap<vk::SurfaceKHR, Arc<Subsurface>>> {
    SURFACES.lock().unwrap_or_else(|e| e.into_inner())
}

/// The app's live instances that enabled the Wayland surface extension.
static WAYLAND_INSTANCES: Mutex<Option<HashSet<vk::Instance>>> = Mutex::new(None);

/// PCI vendor id of NVIDIA, whose driver unloads Wayland for the whole process when one
/// Wayland instance goes (module docs).
pub(crate) const NVIDIA: u32 = 0x10de;

/// # Safety
/// `name` is NUL-terminated.
unsafe extern "system" fn get_instance_proc_addr(
    instance: vk::Instance,
    name: *const c_char,
) -> vk::PFN_vkVoidFunction {
    if name.is_null() {
        return None;
    }
    // SAFETY: per the contract.
    let n = unsafe { CStr::from_ptr(name) };
    if let Some(ours) = lookup(n.to_bytes()) {
        // SAFETY: one of our functions, which the caller casts to its type.
        return Some(unsafe { std::mem::transmute::<usize, unsafe extern "system" fn()>(ours) });
    }
    let gipa: GetInstanceProcAddr = host(c"vkGetInstanceProcAddr")?;
    // SAFETY: forwarding the app's arguments.
    unsafe { gipa(instance, name) }
}

/// # Safety
/// Vulkan's `vkCreateInstance` contract.
unsafe extern "system" fn create_instance(
    info: *const vk::InstanceCreateInfo,
    alloc: *const vk::AllocationCallbacks,
    out: *mut vk::Instance,
) -> vk::Result {
    let Some(f) = host::<vk::PFN_vkCreateInstance>(c"vkCreateInstance") else {
        return vk::Result::ERROR_INITIALIZATION_FAILED;
    };
    if info.is_null() {
        // SAFETY: forwarding the app's arguments.
        return unsafe { f(info, alloc, out) };
    }
    // SAFETY: per the contract: `info` and its extension names are valid.
    let mut copy = unsafe { *info };
    let mut android = false;
    let names: Vec<*const c_char> = if copy.enabled_extension_count == 0 {
        Vec::new()
    } else {
        // SAFETY: per the contract.
        unsafe {
            std::slice::from_raw_parts(
                copy.pp_enabled_extension_names,
                copy.enabled_extension_count as usize,
            )
        }
        .iter()
        .map(|&n| {
            // SAFETY: per the contract.
            if unsafe { CStr::from_ptr(n) } == ANDROID_SURFACE {
                android = true;
                WAYLAND_SURFACE.as_ptr()
            } else {
                n
            }
        })
        .collect()
    };
    if android && !presents() {
        return vk::Result::ERROR_EXTENSION_NOT_PRESENT;
    }
    if !names.is_empty() {
        copy.pp_enabled_extension_names = names.as_ptr();
    }
    // SAFETY: the app's create info with the Android extension renamed.
    let r = unsafe { f(&copy, alloc, out) };
    // SAFETY: the names are NUL-terminated (the app's or ours).
    let wayland = names
        .iter()
        .any(|&n| unsafe { CStr::from_ptr(n) } == WAYLAND_SURFACE);
    if r == vk::Result::SUCCESS && wayland {
        let mut live = WAYLAND_INSTANCES.lock().unwrap_or_else(|e| e.into_inner());
        // SAFETY: the loader wrote the new instance.
        live.get_or_insert_default().insert(unsafe { *out });
    }
    r
}

/// # Safety
/// Vulkan's `vkDestroyInstance` contract.
unsafe extern "system" fn destroy_instance(
    instance: vk::Instance,
    alloc: *const vk::AllocationCallbacks,
) {
    let wayland = WAYLAND_INSTANCES
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .as_mut()
        .is_some_and(|live| live.remove(&instance));
    if wayland && on_nvidia(instance) {
        // Kept for the process's lifetime: destroying it would break every other Wayland
        // instance (module docs). The app has destroyed its devices and surfaces already.
        return;
    }
    if let Some(f) = instance_fn::<vk::PFN_vkDestroyInstance>(instance, c"vkDestroyInstance") {
        // SAFETY: forwarding the app's arguments.
        unsafe { f(instance, alloc) };
    }
}

/// Whether one of `instance`'s physical devices is NVIDIA's.
fn on_nvidia(instance: vk::Instance) -> bool {
    let (Some(enumerate), Some(properties)) = (
        instance_fn::<vk::PFN_vkEnumeratePhysicalDevices>(instance, c"vkEnumeratePhysicalDevices"),
        instance_fn::<vk::PFN_vkGetPhysicalDeviceProperties>(
            instance,
            c"vkGetPhysicalDeviceProperties",
        ),
    ) else {
        return false;
    };
    let mut n = 0;
    // SAFETY: a count query on a live instance.
    if unsafe { enumerate(instance, &mut n, ptr::null_mut()) } != vk::Result::SUCCESS {
        return false;
    }
    let mut devices = vec![vk::PhysicalDevice::null(); n as usize];
    // SAFETY: `n` entries.
    let r = unsafe { enumerate(instance, &mut n, devices.as_mut_ptr()) };
    if r != vk::Result::SUCCESS && r != vk::Result::INCOMPLETE {
        return false;
    }
    devices.truncate(n as usize);
    devices.iter().any(|&d| {
        let mut p = vk::PhysicalDeviceProperties::default();
        // SAFETY: a physical device of the live instance.
        unsafe { properties(d, &mut p) };
        p.vendor_id == NVIDIA
    })
}

/// # Safety
/// Vulkan's `vkEnumerateInstanceExtensionProperties` contract.
unsafe extern "system" fn enumerate_instance_extensions(
    layer: *const c_char,
    count: *mut u32,
    props: *mut vk::ExtensionProperties,
) -> vk::Result {
    let Some(f) = host::<vk::PFN_vkEnumerateInstanceExtensionProperties>(
        c"vkEnumerateInstanceExtensionProperties",
    ) else {
        return vk::Result::ERROR_INITIALIZATION_FAILED;
    };
    if !layer.is_null() {
        // SAFETY: forwarding the app's arguments.
        return unsafe { f(layer, count, props) };
    }
    let mut n = 0;
    // SAFETY: a count query.
    let r = unsafe { f(ptr::null(), &mut n, ptr::null_mut()) };
    if r != vk::Result::SUCCESS {
        return r;
    }
    let mut host_props = vec![vk::ExtensionProperties::default(); n as usize];
    // SAFETY: `n` entries.
    let r = unsafe { f(ptr::null(), &mut n, host_props.as_mut_ptr()) };
    if r != vk::Result::SUCCESS && r != vk::Result::INCOMPLETE {
        return r;
    }
    host_props.truncate(n as usize);
    if let Some(wl) = host_props
        .iter()
        .find(|p| p.extension_name_as_c_str() == Ok(WAYLAND_SURFACE))
        .filter(|_| presents())
    {
        let mut android = vk::ExtensionProperties {
            spec_version: wl.spec_version.min(6),
            ..Default::default()
        };
        for (d, s) in android
            .extension_name
            .iter_mut()
            .zip(ANDROID_SURFACE.to_bytes_with_nul())
        {
            *d = *s as c_char;
        }
        host_props.push(android);
    }
    // SAFETY: per the contract: `count` is valid, `props` null or `*count` entries.
    unsafe {
        if props.is_null() {
            *count = host_props.len() as u32;
            return vk::Result::SUCCESS;
        }
        let room = (*count as usize).min(host_props.len());
        ptr::copy_nonoverlapping(host_props.as_ptr(), props, room);
        *count = room as u32;
        if room < host_props.len() {
            vk::Result::INCOMPLETE
        } else {
            vk::Result::SUCCESS
        }
    }
}

/// The `surface` of a `wl_egl_window` (`wayland-egl-backend.h`).
#[repr(C)]
struct WlEglWindow {
    version: isize,
    width: i32,
    height: i32,
    dx: i32,
    dy: i32,
    attached_width: i32,
    attached_height: i32,
    driver_private: *mut c_void,
    resize_callback: *mut c_void,
    destroy_window_callback: *mut c_void,
    surface: *mut c_void,
}

/// # Safety
/// Vulkan's `vkCreateAndroidSurfaceKHR` contract; `info.window` is our `ANativeWindow`.
unsafe extern "system" fn create_android_surface(
    instance: vk::Instance,
    info: *const vk::AndroidSurfaceCreateInfoKHR,
    alloc: *const vk::AllocationCallbacks,
    out: *mut vk::SurfaceKHR,
) -> vk::Result {
    // SAFETY: per the contract.
    let info = unsafe { &*info };
    if info.window.is_null() {
        return vk::Result::ERROR_NATIVE_WINDOW_IN_USE_KHR;
    }
    // SAFETY: per the contract.
    let sub = unsafe { window(info.window.cast()) }.sub.clone();
    let display = platform().map_or(0, |p| (p.wl_display)());
    let egl = match sub.egl_window() {
        Ok(Some(w)) if display != 0 => w.cast::<WlEglWindow>(),
        Ok(_) => {
            eprintln!("W/droiduin: vkCreateAndroidSurfaceKHR: no Wayland surface (headless)");
            return vk::Result::ERROR_INITIALIZATION_FAILED;
        }
        Err(e) => {
            eprintln!("E/droiduin: vkCreateAndroidSurfaceKHR: {e}");
            return vk::Result::ERROR_INITIALIZATION_FAILED;
        }
    };
    // SAFETY: a live wl_egl_window of the subsurface.
    let (version, surface) = unsafe { ((*egl).version, (*egl).surface) };
    // The swapchain commits buffers of sizes the subsurface never sees: not croppable.
    sub.set_foreign();
    if version != WL_EGL_WINDOW_VERSION || surface.is_null() {
        eprintln!("E/droiduin: vkCreateAndroidSurfaceKHR: wl_egl_window version {version}");
        return vk::Result::ERROR_INITIALIZATION_FAILED;
    }
    let Some(create) =
        instance_fn::<vk::PFN_vkCreateWaylandSurfaceKHR>(instance, c"vkCreateWaylandSurfaceKHR")
    else {
        return vk::Result::ERROR_EXTENSION_NOT_PRESENT;
    };
    let wl = vk::WaylandSurfaceCreateInfoKHR {
        display: display as *mut _,
        surface: surface.cast(),
        ..Default::default()
    };
    // SAFETY: our connection's display and the subsurface's wl_surface, both live while
    // the window is.
    let r = unsafe { create(instance, &wl, alloc, out) };
    if r == vk::Result::SUCCESS {
        // SAFETY: the driver wrote the new surface.
        surfaces().insert(unsafe { *out }, sub);
    }
    r
}

/// # Safety
/// Vulkan's `vkDestroySurfaceKHR` contract.
unsafe extern "system" fn destroy_surface(
    instance: vk::Instance,
    surface: vk::SurfaceKHR,
    alloc: *const vk::AllocationCallbacks,
) {
    surfaces().remove(&surface);
    if let Some(f) = instance_fn::<vk::PFN_vkDestroySurfaceKHR>(instance, c"vkDestroySurfaceKHR") {
        // SAFETY: forwarding the app's arguments.
        unsafe { f(instance, surface, alloc) };
    }
}

/// Sets an undefined current extent to the surface's window size.
fn fix_extent(surface: vk::SurfaceKHR, caps: &mut vk::SurfaceCapabilitiesKHR) {
    if caps.current_extent.width != u32::MAX {
        return;
    }
    if let Some(sub) = surfaces().get(&surface) {
        let (w, h) = sub.size();
        caps.current_extent = vk::Extent2D {
            width: w.clamp(
                caps.min_image_extent.width,
                caps.max_image_extent.width.max(1),
            ),
            height: h.clamp(
                caps.min_image_extent.height,
                caps.max_image_extent.height.max(1),
            ),
        };
    }
}

/// # Safety
/// Vulkan's `vkGetPhysicalDeviceSurfaceCapabilitiesKHR` contract.
unsafe extern "system" fn surface_capabilities(
    device: vk::PhysicalDevice,
    surface: vk::SurfaceKHR,
    caps: *mut vk::SurfaceCapabilitiesKHR,
) -> vk::Result {
    let Some(f) = host::<vk::PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR>(
        c"vkGetPhysicalDeviceSurfaceCapabilitiesKHR",
    ) else {
        return vk::Result::ERROR_INITIALIZATION_FAILED;
    };
    // SAFETY: forwarding the app's arguments.
    let r = unsafe { f(device, surface, caps) };
    if r == vk::Result::SUCCESS {
        // SAFETY: the driver filled `caps`.
        fix_extent(surface, unsafe { &mut *caps });
    }
    r
}

/// # Safety
/// Vulkan's `vkGetPhysicalDeviceSurfaceCapabilities2KHR` contract.
unsafe extern "system" fn surface_capabilities2(
    device: vk::PhysicalDevice,
    info: *const vk::PhysicalDeviceSurfaceInfo2KHR,
    caps: *mut vk::SurfaceCapabilities2KHR,
) -> vk::Result {
    let Some(f) = host::<vk::PFN_vkGetPhysicalDeviceSurfaceCapabilities2KHR>(
        c"vkGetPhysicalDeviceSurfaceCapabilities2KHR",
    ) else {
        return vk::Result::ERROR_EXTENSION_NOT_PRESENT;
    };
    // SAFETY: forwarding the app's arguments.
    let r = unsafe { f(device, info, caps) };
    if r == vk::Result::SUCCESS {
        // SAFETY: valid per the contract; the driver filled `caps`.
        unsafe { fix_extent((*info).surface, &mut (*caps).surface_capabilities) };
    }
    r
}

/// # Safety
/// Vulkan's `vkCreateSwapchainKHR` contract.
unsafe extern "system" fn create_swapchain(
    device: vk::Device,
    info: *const vk::SwapchainCreateInfoKHR,
    alloc: *const vk::AllocationCallbacks,
    out: *mut vk::SwapchainKHR,
) -> vk::Result {
    let Some(f) = host::<vk::PFN_vkCreateSwapchainKHR>(c"vkCreateSwapchainKHR") else {
        return vk::Result::ERROR_INITIALIZATION_FAILED;
    };
    // SAFETY: per the contract.
    let mut copy = unsafe { *info };
    if copy.composite_alpha == vk::CompositeAlphaFlagsKHR::INHERIT
        && surfaces().contains_key(&copy.surface)
    {
        // Android's compositor supports INHERIT; Wayland's WSI may not.
        copy.composite_alpha = vk::CompositeAlphaFlagsKHR::OPAQUE;
    }
    // SAFETY: the app's create info, with a composite alpha the surface supports.
    unsafe { f(device, &copy, alloc, out) }
}
