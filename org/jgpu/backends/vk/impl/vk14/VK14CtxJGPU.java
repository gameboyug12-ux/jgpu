package org.jgpu.backends.vk.impl.vk14;

import org.jgpu.JGPUCtx;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;

/** Headless Vulkan instance. Owns one selected physical device wrapper. */
public final class VK14CtxJGPU implements JGPUCtx {
    private final int version;
    private final VkInstance instance;
    private VK14PhisicalDevice physical;
    private boolean closed;

    public VK14CtxJGPU(int ver) {
        version = switch (ver) { case 0, 14 -> VK_MAKE_VERSION(1,4,0); case 12 -> VK_MAKE_VERSION(1,2,0); default -> ver; };
        if (VK_VERSION_MAJOR(version) != 1 || VK_VERSION_MINOR(version) < 2 || VK_VERSION_MINOR(version) > 4)
            throw new IllegalArgumentException("Request Vulkan 1.2 through 1.4");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var supported = stack.mallocInt(1);
            check(vkEnumerateInstanceVersion(supported), "vkEnumerateInstanceVersion");
            if (Integer.compareUnsigned(supported.get(0), version) < 0)
                throw new IllegalStateException("Vulkan loader does not support requested API version");
            var app = VkApplicationInfo.calloc(stack).sType$Default().pApplicationName(stack.UTF8("JGPU"))
                    .pEngineName(stack.UTF8("JGPU")).apiVersion(version);
            var info = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app);
            var out = stack.mallocPointer(1);
            check(vkCreateInstance(info, null, out), "vkCreateInstance");
            instance = new VkInstance(out.get(0), info);
        }
    }
    public int version() { return version; }
    public void PrintVer() { System.out.println("Vulkan " + VK_VERSION_MAJOR(version) + "." + VK_VERSION_MINOR(version)); }
    public synchronized VkInstance handle() { ensureOpen(); return instance; }
    void ensureOpen() { if (closed) throw new IllegalStateException("Vulkan instance closed"); }
    @Override public synchronized VK14PhisicalDevice initdevice() {
        ensureOpen();
        if (physical != null && !physical.isClosed()) return physical;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var count = stack.mallocInt(1);
            check(vkEnumeratePhysicalDevices(instance, count, null), "vkEnumeratePhysicalDevices");
            if (count.get(0) == 0) throw new IllegalStateException("No Vulkan physical device");
            var out = stack.mallocPointer(count.get(0));
            check(vkEnumeratePhysicalDevices(instance, count, out), "vkEnumeratePhysicalDevices");
            VK14PhisicalDevice best = null;
            int bestScore = -1;
            for (int i=0; i<count.get(0); i++) {
                var candidate = new VkPhysicalDevice(out.get(i), instance);
                var props = VkPhysicalDeviceProperties.calloc(stack);
                vkGetPhysicalDeviceProperties(candidate, props);
                if (Integer.compareUnsigned(props.apiVersion(), version) < 0) continue;
                var familiesCount = stack.mallocInt(1);
                vkGetPhysicalDeviceQueueFamilyProperties(candidate, familiesCount, null);
                var families = VkQueueFamilyProperties.calloc(familiesCount.get(0), stack);
                vkGetPhysicalDeviceQueueFamilyProperties(candidate, familiesCount, families);
                for (int j=0; j<familiesCount.get(0); j++) {
                    int required = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT;
                    if (families.get(j).queueCount() == 0 || (families.get(j).queueFlags() & required) != required) continue;
                    int score = props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU ? 3 :
                        props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU ? 2 : 1;
                    if (score > bestScore) { if(best!=null) best.close(); bestScore=score; best=new VK14PhisicalDevice(this,candidate,j,props.deviceNameString(),props.apiVersion()); }
                    break;
                }
            }
            if (best == null) throw new IllegalStateException("No compatible Vulkan graphics + compute queue for requested version");
            return physical = best;
        }
    }
    @Override public synchronized void close() {
        if (closed) return;
        if (physical != null && !physical.isClosed()) physical.close();
        vkDestroyInstance(instance, null); closed=true;
    }
    public static void check(int status, String operation) {
        if (status != VK_SUCCESS) throw new IllegalStateException(operation + " failed: VkResult=" + status);
    }
}
