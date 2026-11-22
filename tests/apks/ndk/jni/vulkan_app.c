// The renderer of libnativevulkan.so: a Vulkan swapchain on the native window
// (VK_KHR_android_surface), each frame cleared with vkCmdClearColorImage and presented
// (FIFO). Asks for INHERIT composite alpha and sizes the swapchain from the surface's
// current extent, as Android apps do. Built only when the host has Vulkan headers.
#include <vulkan/vulkan_core.h>

#include "native_app.h"

typedef struct {
    VkStructureType sType;
    const void *pNext;
    VkFlags flags;
    ANativeWindow *window;
} VkAndroidSurfaceCreateInfoKHR;
#define VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR 1000008000
VkResult vkCreateAndroidSurfaceKHR(VkInstance, const VkAndroidSurfaceCreateInfoKHR *,
                                   const VkAllocationCallbacks *, VkSurfaceKHR *);

#define MAX_IMAGES 8

struct vk {
    VkInstance instance;
    VkSurfaceKHR surface;
    VkPhysicalDevice gpu;
    VkDevice device;
    VkQueue queue;
    unsigned family;
    VkSwapchainKHR swapchain;
    VkImage images[MAX_IMAGES];
    unsigned count;
    VkCommandPool pool;
    VkCommandBuffer cmd;
    VkSemaphore acquired, rendered;
    VkFence done;
};

static int fail(const char *what, VkResult r) {
    LOG("vulkan %s failed: %d", what, r);
    return 0;
}

static int setup(struct app *app, struct vk *v) {
    VkResult r;
    const char *inst_ext[] = {"VK_KHR_surface", "VK_KHR_android_surface"};
    VkApplicationInfo ai = {.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1};
    VkInstanceCreateInfo ici = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &ai,
                                .enabledExtensionCount = 2, .ppEnabledExtensionNames = inst_ext};
    if ((r = vkCreateInstance(&ici, 0, &v->instance))) return fail("instance", r);
    VkAndroidSurfaceCreateInfoKHR sci = {.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR,
                                         .window = app->window};
    if ((r = vkCreateAndroidSurfaceKHR(v->instance, &sci, 0, &v->surface))) return fail("android surface", r);

    unsigned n = 8;
    VkPhysicalDevice gpus[8];
    vkEnumeratePhysicalDevices(v->instance, &n, gpus);
    for (unsigned i = 0; i < n && !v->gpu; i++) {
        unsigned nq = 16;
        VkQueueFamilyProperties qs[16];
        vkGetPhysicalDeviceQueueFamilyProperties(gpus[i], &nq, qs);
        for (unsigned q = 0; q < nq; q++) {
            VkBool32 present = 0;
            vkGetPhysicalDeviceSurfaceSupportKHR(gpus[i], q, v->surface, &present);
            if ((qs[q].queueFlags & VK_QUEUE_GRAPHICS_BIT) && present) {
                v->gpu = gpus[i];
                v->family = q;
                break;
            }
        }
    }
    if (!v->gpu) return fail("presenting queue", VK_ERROR_FEATURE_NOT_PRESENT);
    float prio = 1;
    VkDeviceQueueCreateInfo qci = {.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
                                   .queueFamilyIndex = v->family, .queueCount = 1, .pQueuePriorities = &prio};
    const char *dev_ext[] = {"VK_KHR_swapchain"};
    VkDeviceCreateInfo dci = {.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1,
                              .pQueueCreateInfos = &qci, .enabledExtensionCount = 1,
                              .ppEnabledExtensionNames = dev_ext};
    if ((r = vkCreateDevice(v->gpu, &dci, 0, &v->device))) return fail("device", r);
    vkGetDeviceQueue(v->device, v->family, 0, &v->queue);

    VkSurfaceCapabilitiesKHR caps;
    if ((r = vkGetPhysicalDeviceSurfaceCapabilitiesKHR(v->gpu, v->surface, &caps))) return fail("caps", r);
    unsigned nf = 32;
    VkSurfaceFormatKHR formats[32];
    vkGetPhysicalDeviceSurfaceFormatsKHR(v->gpu, v->surface, &nf, formats);
    VkSurfaceFormatKHR format = formats[0];
    for (unsigned i = 0; i < nf; i++) {
        // UNORM, so the cleared values are the pixels.
        if (formats[i].format == VK_FORMAT_B8G8R8A8_UNORM || formats[i].format == VK_FORMAT_R8G8B8A8_UNORM) {
            format = formats[i];
            break;
        }
    }
    VkSwapchainCreateInfoKHR swci = {
        .sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR,
        .surface = v->surface,
        .minImageCount = caps.minImageCount + 1 > 3 ? caps.minImageCount + 1 : 3,
        .imageFormat = format.format,
        .imageColorSpace = format.colorSpace,
        .imageExtent = caps.currentExtent,
        .imageArrayLayers = 1,
        .imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,
        .preTransform = caps.currentTransform,
        .compositeAlpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR,
        .presentMode = VK_PRESENT_MODE_FIFO_KHR,
        .clipped = 1,
    };
    if (caps.maxImageCount && swci.minImageCount > caps.maxImageCount) swci.minImageCount = caps.maxImageCount;
    if ((r = vkCreateSwapchainKHR(v->device, &swci, 0, &v->swapchain))) return fail("swapchain", r);
    v->count = MAX_IMAGES;
    vkGetSwapchainImagesKHR(v->device, v->swapchain, &v->count, v->images);
    LOG("vulkan swapchain %ux%u format %d images %u", caps.currentExtent.width, caps.currentExtent.height,
        format.format, v->count);

    VkCommandPoolCreateInfo pci = {.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                   .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,
                                   .queueFamilyIndex = v->family};
    vkCreateCommandPool(v->device, &pci, 0, &v->pool);
    VkCommandBufferAllocateInfo cai = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                                       .commandPool = v->pool, .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                                       .commandBufferCount = 1};
    vkAllocateCommandBuffers(v->device, &cai, &v->cmd);
    VkSemaphoreCreateInfo semi = {.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    vkCreateSemaphore(v->device, &semi, 0, &v->acquired);
    vkCreateSemaphore(v->device, &semi, 0, &v->rendered);
    VkFenceCreateInfo fi = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    vkCreateFence(v->device, &fi, 0, &v->done);
    return 1;
}

static void barrier(VkCommandBuffer cmd, VkImage image, VkImageLayout from, VkImageLayout to) {
    VkImageMemoryBarrier b = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask = from == VK_IMAGE_LAYOUT_UNDEFINED ? 0 : VK_ACCESS_TRANSFER_WRITE_BIT,
        .dstAccessMask = to == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL ? VK_ACCESS_TRANSFER_WRITE_BIT : 0,
        .oldLayout = from,
        .newLayout = to,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .image = image,
        .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1},
    };
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                         VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, 0, 0, 0, 1, &b);
}

void renderer_init(struct app *app) {
    struct vk *v = calloc(1, sizeof *v);
    app->renderer = v;
    if (!setup(app, v)) {
        renderer_term(app);
        app->renderer = 0;
    }
}

void renderer_draw(struct app *app, unsigned c) {
    struct vk *v = app->renderer;
    unsigned i;
    VkResult r = vkAcquireNextImageKHR(v->device, v->swapchain, ~0ull, v->acquired, 0, &i);
    if (r && r != VK_SUBOPTIMAL_KHR) {
        fail("acquire", r);
        return;
    }
    VkCommandBufferBeginInfo bi = {.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                   .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT};
    vkResetCommandBuffer(v->cmd, 0);
    vkBeginCommandBuffer(v->cmd, &bi);
    barrier(v->cmd, v->images[i], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
    VkClearColorValue color = {.float32 = {(c >> 16 & 0xff) / 255.0f, (c >> 8 & 0xff) / 255.0f,
                                           (c & 0xff) / 255.0f, 1}};
    VkImageSubresourceRange range = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdClearColorImage(v->cmd, v->images[i], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &color, 1, &range);
    barrier(v->cmd, v->images[i], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
    vkEndCommandBuffer(v->cmd);
    VkPipelineStageFlags wait = VK_PIPELINE_STAGE_TRANSFER_BIT;
    VkSubmitInfo si = {.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .waitSemaphoreCount = 1,
                       .pWaitSemaphores = &v->acquired, .pWaitDstStageMask = &wait, .commandBufferCount = 1,
                       .pCommandBuffers = &v->cmd, .signalSemaphoreCount = 1, .pSignalSemaphores = &v->rendered};
    vkQueueSubmit(v->queue, 1, &si, v->done);
    VkPresentInfoKHR pi = {.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, .waitSemaphoreCount = 1,
                           .pWaitSemaphores = &v->rendered, .swapchainCount = 1, .pSwapchains = &v->swapchain,
                           .pImageIndices = &i};
    if ((r = vkQueuePresentKHR(v->queue, &pi)) && r != VK_SUBOPTIMAL_KHR) fail("present", r);
    vkWaitForFences(v->device, 1, &v->done, 1, ~0ull);
    vkResetFences(v->device, 1, &v->done);
}

void renderer_term(struct app *app) {
    struct vk *v = app->renderer;
    if (v->device) {
        vkDeviceWaitIdle(v->device);
        vkDestroyFence(v->device, v->done, 0);
        vkDestroySemaphore(v->device, v->rendered, 0);
        vkDestroySemaphore(v->device, v->acquired, 0);
        vkDestroyCommandPool(v->device, v->pool, 0);
        vkDestroySwapchainKHR(v->device, v->swapchain, 0);
        vkDestroyDevice(v->device, 0);
    }
    if (v->surface) vkDestroySurfaceKHR(v->instance, v->surface, 0);
    if (v->instance) vkDestroyInstance(v->instance, 0);
    free(v);
}
