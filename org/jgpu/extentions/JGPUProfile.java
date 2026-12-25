package org.jgpu.extentions;

import org.jgpu.backends.vk.impl.vk14.VK14PhisicalDevice;
import static org.lwjgl.vulkan.VK10.*;

/** Runtime capabilities; support does not imply optional features were enabled. */
public record JGPUProfile(int apiVersion, String deviceName, boolean enabledJGPUPP) {
    public static JGPUProfile query(VK14PhisicalDevice physical) {
        return new JGPUProfile(physical.apiVersion(),physical.name(),false);
    }
    public boolean hasVK14() { return Integer.compareUnsigned(apiVersion,VK_MAKE_VERSION(1,4,0))>=0; }
}
