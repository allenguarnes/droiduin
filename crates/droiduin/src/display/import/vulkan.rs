//! A dmabuf plane as a Vulkan image: `VK_EXT_external_memory_dma_buf` brings the memory in,
//! `VK_EXT_image_drm_format_modifier` says how the driver that wrote it laid it out.
//!
//! An [`Importer`] works on a device made with [`EXTENSIONS`] (the window renderer's, or the
//! probe's [`Offscreen`] one). The image starts in `VK_IMAGE_LAYOUT_UNDEFINED`, as every
//! imported image does; drivers keep an imported image's contents over the first transition
//! (what compositors rely on for client buffers).
//!
//! Spec: VK_EXT_image_drm_format_modifier, VK_EXT_external_memory_dma_buf,
//! VK_KHR_external_memory_fd.

use std::{
    ffi::{CStr, c_void},
    mem::ManuallyDrop,
    os::fd::RawFd,
    ptr,
};

use ash::{Device, Entry, Instance, ext, khr, vk, vk::Handle};
use skia_safe::gpu::{
    BackendTexture, DirectContext, backend_textures, direct_contexts, vk as skvk,
};

use super::PlaneFormat;

/// The device extensions an [`Importer`] needs (`VK_KHR_image_format_list` is what the
/// modifier extension requires of a Vulkan 1.1 device).
pub(crate) const EXTENSIONS: [&CStr; 5] = [
    ext::queue_family_foreign::NAME,
    khr::external_memory_fd::NAME,
    ext::external_memory_dma_buf::NAME,
    khr::image_format_list::NAME,
    ext::image_drm_format_modifier::NAME,
];

/// The first extension an [`Importer`] needs that is not among `available`.
fn missing(available: &[vk::ExtensionProperties]) -> Option<&'static CStr> {
    EXTENSIONS.into_iter().find(|want| {
        !available
            .iter()
            .any(|e| e.extension_name_as_c_str() == Ok(*want))
    })
}

/// Whether a device with `available` extensions can have an [`Importer`].
pub(crate) fn supported(available: &[vk::ExtensionProperties]) -> bool {
    missing(available).is_none()
}

/// What a plane's image is made for: sampling. Skia takes no texture without the transfer
/// usages (it reads pixels back and copies with them).
const USAGE: vk::ImageUsageFlags = vk::ImageUsageFlags::from_raw(
    vk::ImageUsageFlags::SAMPLED.as_raw()
        | vk::ImageUsageFlags::TRANSFER_SRC.as_raw()
        | vk::ImageUsageFlags::TRANSFER_DST.as_raw(),
);

fn vk_format(format: PlaneFormat) -> vk::Format {
    match format {
        PlaneFormat::R8 => vk::Format::R8_UNORM,
        PlaneFormat::Rg8 => vk::Format::R8G8_UNORM,
        PlaneFormat::R16 => vk::Format::R16_UNORM,
        PlaneFormat::Rg16 => vk::Format::R16G16_UNORM,
    }
}

/// An imported plane: the image and the dmabuf's memory bound to it.
pub(crate) struct Plane {
    image: vk::Image,
    memory: vk::DeviceMemory,
    format: vk::Format,
    size: (u32, u32),
}

impl Plane {
    /// The plane as a texture Skia samples. The image must outlive every Skia image made of
    /// it and the GPU work that draws them.
    pub(crate) fn texture(&self) -> BackendTexture {
        // SAFETY: a live image of the context's device (the caller keeps it alive, see
        // above); Skia allocates nothing for a wrapped texture.
        unsafe {
            let mut info = skvk::ImageInfo::new(
                self.image.as_raw() as _,
                skvk::Alloc::default(),
                skvk::ImageTiling::DRM_FORMAT_MODIFIER_EXT,
                // What another API wrote is kept only when the image is taken over from the
                // foreign queue family in the layout it was left in, which for memory from
                // outside Vulkan is GENERAL (as compositors import dmabufs): Skia makes that
                // transfer when it first samples the image.
                skvk::ImageLayout::GENERAL,
                std::mem::transmute::<vk::Format, skvk::Format>(self.format),
                1,
                Some(vk::QUEUE_FAMILY_FOREIGN_EXT),
                None,
                None,
                None,
            );
            info.image_usage_flags = USAGE.as_raw();
            info.sample_count = 1;
            backend_textures::make_vk((self.size.0 as i32, self.size.1 as i32), &info, "")
        }
    }
}

/// Imports dmabuf planes into one device.
pub(crate) struct Importer {
    instance: Instance,
    physical: vk::PhysicalDevice,
    device: Device,
    fd_fn: khr::external_memory_fd::Device,
}

impl Importer {
    /// For `device` of `physical`, made with [`EXTENSIONS`]; both outlive the importer and
    /// its planes.
    pub(crate) fn new(instance: &Instance, physical: vk::PhysicalDevice, device: &Device) -> Self {
        Importer {
            instance: instance.clone(),
            physical,
            device: device.clone(),
            fd_fn: khr::external_memory_fd::Device::new(instance, device),
        }
    }

    /// The plane of `size` px at `offset` of dmabuf `fd` (borrowed), rows `pitch` bytes
    /// apart, laid out as `modifier`; or what the driver refused.
    pub(crate) fn plane(
        &self,
        fd: RawFd,
        offset: u32,
        pitch: u32,
        modifier: u64,
        format: PlaneFormat,
        size: (u32, u32),
    ) -> Result<Plane, String> {
        let (name, format) = (format, vk_format(format));
        let handle = vk::ExternalMemoryHandleTypeFlags::DMA_BUF_EXT;
        let usage = USAGE;
        // SAFETY (whole body): valid infos for a live device; every object made here is
        // destroyed on the error paths.
        unsafe {
            let mut drm = vk::PhysicalDeviceImageDrmFormatModifierInfoEXT::default()
                .drm_format_modifier(modifier)
                .sharing_mode(vk::SharingMode::EXCLUSIVE);
            let mut external =
                vk::PhysicalDeviceExternalImageFormatInfo::default().handle_type(handle);
            let query = vk::PhysicalDeviceImageFormatInfo2::default()
                .format(format)
                .ty(vk::ImageType::TYPE_2D)
                .tiling(vk::ImageTiling::DRM_FORMAT_MODIFIER_EXT)
                .usage(usage)
                .push_next(&mut drm)
                .push_next(&mut external);
            let mut external_props = vk::ExternalImageFormatProperties::default();
            let mut props = vk::ImageFormatProperties2::default().push_next(&mut external_props);
            self.instance
                .get_physical_device_image_format_properties2(self.physical, &query, &mut props)
                .map_err(|e| format!("{name:?} with modifier {modifier:#x}: {e}"))?;
            let features = external_props
                .external_memory_properties
                .external_memory_features;
            if !features.contains(vk::ExternalMemoryFeatureFlags::IMPORTABLE) {
                return Err(format!(
                    "{name:?} with modifier {modifier:#x} is not importable"
                ));
            }
            let layouts = [vk::SubresourceLayout::default()
                .offset(offset.into())
                .row_pitch(pitch.into())];
            let mut explicit = vk::ImageDrmFormatModifierExplicitCreateInfoEXT::default()
                .drm_format_modifier(modifier)
                .plane_layouts(&layouts);
            let mut external = vk::ExternalMemoryImageCreateInfo::default().handle_types(handle);
            let info = vk::ImageCreateInfo::default()
                .image_type(vk::ImageType::TYPE_2D)
                .format(format)
                .extent(vk::Extent3D {
                    width: size.0,
                    height: size.1,
                    depth: 1,
                })
                .mip_levels(1)
                .array_layers(1)
                .samples(vk::SampleCountFlags::TYPE_1)
                .tiling(vk::ImageTiling::DRM_FORMAT_MODIFIER_EXT)
                .usage(usage)
                .sharing_mode(vk::SharingMode::EXCLUSIVE)
                .initial_layout(vk::ImageLayout::UNDEFINED)
                .push_next(&mut explicit)
                .push_next(&mut external);
            let image = self
                .device
                .create_image(&info, None)
                .map_err(|e| format!("vkCreateImage: {e}"))?;
            let fail = |what: &str, e: vk::Result| {
                self.device.destroy_image(image, None);
                format!("{what}: {e}")
            };
            let needs = self.device.get_image_memory_requirements(image);
            let mut fd_props = vk::MemoryFdPropertiesKHR::default();
            self.fd_fn
                .get_memory_fd_properties(handle, fd, &mut fd_props)
                .map_err(|e| fail("vkGetMemoryFdPropertiesKHR", e))?;
            let types = needs.memory_type_bits & fd_props.memory_type_bits;
            if types == 0 {
                return Err(fail(
                    "no memory type for the dmabuf",
                    vk::Result::ERROR_FORMAT_NOT_SUPPORTED,
                ));
            }
            // The whole dmabuf is the payload (the plane may sit at an offset in it).
            let whole = libc::lseek(fd, 0, libc::SEEK_END);
            let bytes = needs.size.max(u64::try_from(whole).unwrap_or(0));
            // Vulkan owns the descriptor of a successful import.
            let owned = libc::fcntl(fd, libc::F_DUPFD_CLOEXEC, 0);
            if owned < 0 {
                return Err(fail("dup", vk::Result::ERROR_TOO_MANY_OBJECTS));
            }
            let mut import = vk::ImportMemoryFdInfoKHR::default()
                .handle_type(handle)
                .fd(owned);
            let mut dedicated = vk::MemoryDedicatedAllocateInfo::default().image(image);
            let mut alloc = vk::MemoryAllocateInfo::default()
                .allocation_size(bytes)
                .memory_type_index(types.trailing_zeros())
                .push_next(&mut import);
            if features.contains(vk::ExternalMemoryFeatureFlags::DEDICATED_ONLY) {
                alloc = alloc.push_next(&mut dedicated);
            }
            let memory = self.device.allocate_memory(&alloc, None).map_err(|e| {
                libc::close(owned);
                fail("vkAllocateMemory", e)
            })?;
            if let Err(e) = self.device.bind_image_memory(image, memory, 0) {
                self.device.free_memory(memory, None);
                return Err(fail("vkBindImageMemory", e));
            }
            Ok(Plane {
                image,
                memory,
                format,
                size,
            })
        }
    }

    /// Waits for the device to finish its submitted work.
    pub(crate) fn settle(&self) {
        // SAFETY: the render thread, which makes every submission to the device.
        unsafe { self.device.device_wait_idle().ok() };
    }

    /// Frees `plane`. No Skia image of it is left, and the GPU work that drew them is done.
    pub(crate) fn destroy(&self, plane: Plane) {
        // SAFETY: the plane's own objects, unused per the contract.
        unsafe {
            self.device.destroy_image(plane.image, None);
            self.device.free_memory(plane.memory, None);
        }
    }
}

/// `get_proc` for a Skia Vulkan context over `entry` and `instance`.
pub(crate) fn skia_proc(entry: &Entry, instance: &Instance, of: skvk::GetProcOf) -> *const c_void {
    // SAFETY: Skia passes valid handles of this instance/device and NUL-terminated names.
    let f = unsafe {
        match of {
            skvk::GetProcOf::Instance(i, name) => {
                entry.get_instance_proc_addr(vk::Instance::from_raw(i as u64), name)
            }
            skvk::GetProcOf::Device(d, name) => {
                (instance.fp_v1_0().get_device_proc_addr)(vk::Device::from_raw(d as u64), name)
            }
        }
    };
    f.map_or(ptr::null(), |f| f as *const c_void)
}

/// A device with a Skia context and no window: where the codec probe proves the import.
pub(crate) struct Offscreen {
    entry: Entry,
    instance: Instance,
    device: Device,
    /// Dropped by hand, before the device.
    context: ManuallyDrop<DirectContext>,
    importer: Importer,
}

impl Offscreen {
    /// On the GPU the window renderer picks (discrete, then integrated, then virtual); why
    /// not, when there is none that imports.
    pub(crate) fn new() -> Result<Offscreen, String> {
        // SAFETY: loads the system Vulkan loader; its entry points follow the Vulkan ABI.
        let entry = unsafe { Entry::load() }.map_err(|e| e.to_string())?;
        let app = vk::ApplicationInfo::default()
            .application_name(c"droiduin")
            .api_version(vk::API_VERSION_1_1);
        let info = vk::InstanceCreateInfo::default().application_info(&app);
        // SAFETY: valid create info.
        let instance = unsafe { entry.create_instance(&info, None) }.map_err(|e| e.to_string())?;
        // SAFETY: the instance has no children on the error path.
        Self::with_instance(&entry, &instance).inspect_err(|_| unsafe {
            instance.destroy_instance(None);
        })
    }

    fn with_instance(entry: &Entry, instance: &Instance) -> Result<Offscreen, String> {
        // SAFETY (whole body): handles of `instance`; the device is destroyed on the error
        // path after it.
        unsafe {
            let mut best: Option<(u32, vk::PhysicalDevice, u32)> = None;
            for pd in instance
                .enumerate_physical_devices()
                .map_err(|e| e.to_string())?
            {
                let props = instance.get_physical_device_properties(pd);
                let rank = match props.device_type {
                    vk::PhysicalDeviceType::DISCRETE_GPU => 3,
                    vk::PhysicalDeviceType::INTEGRATED_GPU => 2,
                    vk::PhysicalDeviceType::VIRTUAL_GPU => 1,
                    _ => continue,
                };
                if props.api_version < vk::API_VERSION_1_1 || best.is_some_and(|b| b.0 >= rank) {
                    continue;
                }
                let families = instance.get_physical_device_queue_family_properties(pd);
                if let Some(family) = families
                    .iter()
                    .position(|f| f.queue_flags.contains(vk::QueueFlags::GRAPHICS))
                {
                    best = Some((rank, pd, family as u32));
                }
            }
            let (_, physical, family) = best.ok_or("no GPU")?;
            let available = instance
                .enumerate_device_extension_properties(physical)
                .unwrap_or_default();
            if let Some(name) = missing(&available) {
                return Err(format!(
                    "the Vulkan driver lacks {}",
                    name.to_string_lossy()
                ));
            }
            let names = EXTENSIONS.map(CStr::as_ptr);
            let priority = [1.0];
            let queues = [vk::DeviceQueueCreateInfo::default()
                .queue_family_index(family)
                .queue_priorities(&priority)];
            let info = vk::DeviceCreateInfo::default()
                .queue_create_infos(&queues)
                .enabled_extension_names(&names);
            let device = instance
                .create_device(physical, &info, None)
                .map_err(|e| format!("vkCreateDevice: {e}"))?;
            let queue = device.get_device_queue(family, 0);
            let get_proc = |of| skia_proc(entry, instance, of);
            let extensions = EXTENSIONS.map(|n| n.to_str().unwrap_or_default());
            let backend = skvk::BackendContext::new_builder(
                instance.handle().as_raw() as _,
                physical.as_raw() as _,
                device.handle().as_raw() as _,
                (queue.as_raw() as _, family as usize),
                &get_proc,
                Some(skvk::Version::new(1, 1, 0)),
            )
            .with_extensions(&[], &extensions)
            .build();
            let Some(context) = direct_contexts::make_vulkan(&backend, None) else {
                device.destroy_device(None);
                return Err("Skia rejected the Vulkan device".into());
            };
            Ok(Offscreen {
                entry: entry.clone(),
                instance: instance.clone(),
                importer: Importer::new(instance, physical, &device),
                device,
                context: ManuallyDrop::new(context),
            })
        }
    }

    pub(crate) fn context(&mut self) -> &mut DirectContext {
        &mut self.context
    }

    pub(crate) fn importer(&self) -> &Importer {
        &self.importer
    }

    /// Submits what Skia drew and waits for the GPU to finish it: imported planes no image
    /// draws any more may be destroyed after.
    pub(crate) fn finish(&mut self) {
        let _ = self.context.flush_submit_and_sync_cpu();
        // SAFETY: a live device.
        unsafe { self.device.device_wait_idle().ok() };
    }
}

impl Drop for Offscreen {
    fn drop(&mut self) {
        let _ = self.context.flush_submit_and_sync_cpu();
        // SAFETY: teardown in dependency order on an idle device; `entry` keeps the loader
        // loaded until the instance is gone.
        unsafe {
            self.device.device_wait_idle().ok();
            ManuallyDrop::drop(&mut self.context);
            self.device.destroy_device(None);
            self.instance.destroy_instance(None);
        }
        let _ = &self.entry;
    }
}
