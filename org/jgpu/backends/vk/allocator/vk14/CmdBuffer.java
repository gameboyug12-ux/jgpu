package org.jgpu.backends.vk.allocator.vk14;

import java.nio.LongBuffer;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VK14;

public final class CmdBuffer {

    private CmdBuffer() {}

    /** Pool access must be externally synchronized. All submitted work must be finished. */
    public static void destroyPool(VkDevice device, long pool) {
        VK14.vkDestroyCommandPool(device, pool, null);
    }

    /** Only call when this command buffer is not pending on a queue. */
    public static void free(VkDevice device, long pool, VkCommandBuffer buffer) {
        VK14.vkFreeCommandBuffers(device, pool, buffer);
    }

    /** One-time transfer submission. Caller owns the fence and queue synchronization. */
    public static void submit(org.lwjgl.vulkan.VkQueue queue, VkCommandBuffer buffer, long fence) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var info = org.lwjgl.vulkan.VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(buffer.address()));
            check(VK14.vkQueueSubmit(queue, info, fence), "vkQueueSubmit");
        }
    }

    /** Record a copy; caller supplies transfer barriers and valid transfer usages/ranges. */
    public static void copy(VkCommandBuffer commands, long source, long destination,
                            long sourceOffset, long destinationOffset, long bytes) {
        if (sourceOffset < 0 || destinationOffset < 0 || bytes <= 0)
            throw new IllegalArgumentException("Invalid copy range");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var region = org.lwjgl.vulkan.VkBufferCopy.calloc(1, stack);
            region.get(0).srcOffset(sourceOffset).dstOffset(destinationOffset).size(bytes);
            VK14.vkCmdCopyBuffer(commands, source, destination, region);
        }
    }

    public static long createPool(VkDevice device, int queueFamilyIndex) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandPoolCreateInfo info =
                    VkCommandPoolCreateInfo.calloc(stack)
                            .sType$Default()
                            .queueFamilyIndex(queueFamilyIndex)
                            .flags(VK14.VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);

            LongBuffer resultPool = stack.mallocLong(1);

            check(
                    VK14.vkCreateCommandPool(device, info, null, resultPool),
                    "vkCreateCommandPool"
            );

            return resultPool.get(0);
        }
    }

    public static VkCommandBuffer allocate(
            VkDevice device,
            long commandPool
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBufferAllocateInfo info =
                    VkCommandBufferAllocateInfo.calloc(stack)
                            .sType$Default()
                            .commandPool(commandPool)
                            .level(VK14.VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                            .commandBufferCount(1);

            PointerBuffer resultBuffer = stack.mallocPointer(1);

            check(
                    VK14.vkAllocateCommandBuffers(device, info, resultBuffer),
                    "vkAllocateCommandBuffers"
            );

            return new VkCommandBuffer(resultBuffer.get(0), device);
        }
    }

    public static void begin(VkCommandBuffer commandBuffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBufferBeginInfo info =
                    VkCommandBufferBeginInfo.calloc(stack)
                            .sType$Default()
                            .flags(VK14.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);

            check(
                    VK14.vkBeginCommandBuffer(commandBuffer, info),
                    "vkBeginCommandBuffer"
            );
        }
    }

    public static void end(VkCommandBuffer commandBuffer) {
        check(VK14.vkEndCommandBuffer(commandBuffer), "vkEndCommandBuffer");
    }

    private static void check(int result, String operation) {
        if (result != VK14.VK_SUCCESS) {
            throw new IllegalStateException(
                    operation + " failed: VkResult=" + result
            );
        }
    }
}
