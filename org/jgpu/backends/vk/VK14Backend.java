package org.jgpu.backends.vk;
import org.jgpu.backends.vk.impl.vk14.VK14JGPU;
/** Factory for the LWJGL Vulkan backend. */
public final class VK14Backend {
    private VK14Backend() {}
    public static VK14JGPU create() { return new VK14JGPU(); }
}
