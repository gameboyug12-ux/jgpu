package org.jgpu.extentions.impl.vk;
import java.util.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.jgpu.backends.vk.impl.vk14.VK14CtxJGPU.check;

/** Enumerates advertised Vulkan extensions; the caller must enable needed extensions when creating a device. */
public final class VKExtentions {
    private VKExtentions(){}
    public static Set<String> deviceExtensions(VkPhysicalDevice physical) {
        try(MemoryStack stack=MemoryStack.stackPush()) {
            var count=stack.mallocInt(1);
            check(vkEnumerateDeviceExtensionProperties(physical,(String)null,count,null),"enumerate device extensions");
            var extensions=VkExtensionProperties.calloc(count.get(0),stack);
            check(vkEnumerateDeviceExtensionProperties(physical,(String)null,count,extensions),"enumerate device extensions");
            Set<String> names=new TreeSet<>();
            for(int i=0;i<count.get(0);i++) names.add(extensions.get(i).extensionNameString());
            return Collections.unmodifiableSet(names);
        }
    }
}
