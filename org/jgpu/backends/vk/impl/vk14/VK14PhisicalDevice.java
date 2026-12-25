package org.jgpu.backends.vk.impl.vk14;

import org.jgpu.JGPUPhyisicalDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;
import static org.lwjgl.vulkan.VK10.*;

public final class VK14PhisicalDevice implements JGPUPhyisicalDevice {
    final VK14CtxJGPU context;
    private final VkPhysicalDevice physical;
    private final int family, version;
    private final String name;
    private boolean closed;
    private VK14LogicalDevice logical;
    VK14PhisicalDevice(VK14CtxJGPU context, VkPhysicalDevice physical, int family, String name, int version) {
        this.context=context; this.physical=physical; this.family=family; this.name=name; this.version=version;
    }
    public VkPhysicalDevice handle() { synchronized(context) { ensureOpen(); return physical; } }
    public int queueFamily() { return family; }
    public int apiVersion() { return version; }
    public String name() { return name; }
    @Override public String getBackend() { return "Vulkan " + VK_VERSION_MAJOR(context.version()) + "." + VK_VERSION_MINOR(context.version()); }
    @Override public VK14PhisicalDevice init() { synchronized(context) { ensureOpen(); return this; } }
    @Override public VK14LogicalDevice createLogicalDevice() { synchronized(context) {
        ensureOpen();
        if (logical != null && !logical.isClosed()) throw new IllegalStateException("Logical device already created");
        return logical = new VK14LogicalDevice(this);
    }}
    boolean isClosed() { return closed; }
    void ensureOpen() { context.ensureOpen(); if (closed) throw new IllegalStateException("Physical device closed"); }
    @Override public void close() { synchronized(context) {
        if (closed) return;
        if (logical != null && !logical.isClosed()) throw new IllegalStateException("Close logical device first");
        closed=true; // Physical devices are owned by the Vulkan instance.
    }}
}
