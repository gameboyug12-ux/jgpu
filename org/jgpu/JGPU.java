package org.jgpu;

import org.jgpu.backends.vk.impl.vk14.VK14JGPU;

/** Entry point for the Vulkan implementation. */
public interface JGPU extends AutoCloseable {
    static JGPU create() { return new VK14JGPU(); }
    JGPUCtx initvk(int ver);
    @Override void close();
}
