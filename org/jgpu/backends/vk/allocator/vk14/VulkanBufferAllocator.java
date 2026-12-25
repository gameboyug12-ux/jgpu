package org.jgpu.backends.vk.allocator.vk14;

import java.nio.LongBuffer;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;

/**
 * Vulkan 1.1+ memory manager: pooled device/coherent host buffers and standalone non-coherent host buffers/images.
 * Sparse, protected, external and device-address resources are not supported.
 * Host mappings require caller synchronization; flush/invalidate do not wait for GPU work.
 * External use/destroy of buffers and device must be synchronized by caller.
 */
public final class VulkanBufferAllocator implements AutoCloseable {
    public static final long BLOCK_BYTES = 4L * 1024 * 1024;
    private final VkDevice device;
    private final int[] flags;
    private final List<Block> blocks = new ArrayList<>();
    private int active;
    private boolean closed;
    private final DeferredFreeQueue deferred = new DeferredFreeQueue();
    private final List<Image> images = new ArrayList<>();

    private static final class Block {
        final long memory;
        final int type;
        final long capacity;
        final boolean pooled;
        final BlockAllocator ranges;
        int active;
        long mapped;
        Block(long memory, int type, long capacity, boolean pooled) {
            this.memory = memory; this.type = type; this.capacity = capacity; this.pooled = pooled;
            this.ranges = new BlockAllocator(capacity);
        }
    }

    public VulkanBufferAllocator(VkPhysicalDevice physical, VkDevice device) {
        this.device = Objects.requireNonNull(device);
        Objects.requireNonNull(physical);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var properties = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physical, properties);
            flags = new int[properties.memoryTypeCount()];
            for (int i = 0; i < flags.length; i++)
                flags[i] = properties.memoryTypes(i).propertyFlags();
        }
    }

    /**
     * Creates an ordinary exclusive-sharing buffer and binds pooled memory.
     * Larger and Vulkan-required dedicated allocations have standalone blocks.
     * Non-coherent host buffers use isolated blocks, permitting whole-block cache operations.
     */
    public synchronized Buffer createBuffer(long bytes, int usage, int requiredMemoryFlags) {
        if (closed) throw new IllegalStateException("allocator closed");
        if (bytes <= 0 || usage == 0) throw new IllegalArgumentException("invalid buffer");
        final int forbidden = 0x00020000;
        if ((usage & forbidden) != 0) throw new IllegalArgumentException("device address / protected paths unsupported");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var ci = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(bytes).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateBuffer(device, ci, null, out), "vkCreateBuffer");
            long buffer = out.get(0);
            Block block = null;
            long offset = -1;
            try {
                var dedicated = VkMemoryDedicatedRequirements.calloc(stack).sType$Default();
                var req2 = VkMemoryRequirements2.calloc(stack).sType$Default().pNext(dedicated.address());
                var query = VkBufferMemoryRequirementsInfo2.calloc(stack).sType$Default().buffer(buffer);
                vkGetBufferMemoryRequirements2(device, query, req2);
                var req = req2.memoryRequirements();
                long size = req.size(), alignment = req.alignment();
                int type = selectType(req.memoryTypeBits(), requiredMemoryFlags);
                boolean standalone = dedicated.requiresDedicatedAllocation()
                        || dedicated.prefersDedicatedAllocation() || size > BLOCK_BYTES
                        || ((flags[type] & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) != 0
                        && (flags[type] & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) == 0);
                if (!standalone) {
                    for (Block b : blocks) {
                        if (b.type != type || !b.pooled) continue;
                        offset = b.ranges.allocate(size, alignment);
                        if (offset >= 0) { block = b; break; }
                    }
                }
                if (block == null) {
                    long capacity = standalone ? size : BLOCK_BYTES;
                    var alloc = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                            .allocationSize(capacity).memoryTypeIndex(type);
                    if (dedicated.requiresDedicatedAllocation() || dedicated.prefersDedicatedAllocation()) {
                        var info = VkMemoryDedicatedAllocateInfo.calloc(stack).sType$Default().buffer(buffer);
                        alloc.pNext(info.address());
                    }
                    LongBuffer memory = stack.mallocLong(1);
                    check(vkAllocateMemory(device, alloc, null, memory), "vkAllocateMemory");
                    block = new Block(memory.get(0), type, capacity, !standalone);
                    blocks.add(block);
                    offset = block.ranges.allocate(size, alignment);
                    if (offset < 0) throw new IllegalStateException("Allocation does not fit new block");
                }
                check(vkBindBufferMemory(device, buffer, block.memory, offset), "vkBindBufferMemory");
                Buffer result = new Buffer(this, block, buffer, offset, bytes, size);
                block.active++; active++;
                return result;
            } catch (RuntimeException | Error ex) {
                vkDestroyBuffer(device, buffer, null);
                if (block != null && offset >= 0) block.ranges.free(offset);
                if (block != null && block.active == 0 && blocks.remove(block)) {
                    if (block.mapped != 0) vkUnmapMemory(device, block.memory);
                    vkFreeMemory(device, block.memory, null);
                }
                throw ex;
            }
        }
    }

    private int selectType(int bits, int required) {
        for (int i = 0; i < flags.length; i++)
            if ((bits & (1 << i)) != 0 && (flags[i] & required) == required
                    && (flags[i] & (VK_MEMORY_PROPERTY_PROTECTED_BIT | VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT)) == 0)
                return i;
        throw new IllegalStateException("No compatible Vulkan memory type");
    }
    private static void check(int result, String operation) {
        if (result != VK_SUCCESS) throw new IllegalStateException(operation + " VkResult=" + result);
    }

    /** Caller must ensure GPU is finished and no other thread uses this buffer. */
    private synchronized void release(Buffer buffer) {
        if (buffer.closed) return;
        if (buffer.scheduled) throw new IllegalStateException("Buffer is queued for deferred release");
        vkDestroyBuffer(device, buffer.handle, null);
        buffer.block.ranges.free(buffer.offset);
        buffer.block.active--; active--;
        buffer.closed = true;
        if (buffer.block.active == 0 && (!buffer.block.pooled || blocks.stream().anyMatch(
                other -> other != buffer.block && other.pooled && other.type == buffer.block.type && other.active == 0))
                && blocks.remove(buffer.block)) {
            if (buffer.block.mapped != 0) vkUnmapMemory(device, buffer.block.memory);
            vkFreeMemory(device, buffer.block.memory, null);
        }
    }

    /** Release cached empty pool blocks explicitly to reduce reserved GPU memory. */
    public synchronized void trim() {
        if (closed) throw new IllegalStateException("allocator closed");
        var it = blocks.iterator();
        while (it.hasNext()) {
            Block b = it.next();
            if (b.active == 0) {
                if (b.mapped != 0) vkUnmapMemory(device, b.memory);
                vkFreeMemory(device, b.memory, null);
                it.remove();
            }
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        if (active != 0 || !images.isEmpty()) throw new IllegalStateException("Resources still alive");
        for (Block block : blocks) {
            if (block.mapped != 0) vkUnmapMemory(device, block.memory);
            vkFreeMemory(device, block.memory, null);
        }
        blocks.clear(); closed = true;
    }

    public static final class Buffer implements AutoCloseable {
        private final VulkanBufferAllocator owner;
        private final Block block;
        private final long handle, offset, size, allocationSize;
        private boolean closed;
        private boolean scheduled;
        private Buffer(VulkanBufferAllocator owner, Block block, long handle, long offset, long size, long allocationSize) {
            this.owner=owner; this.block=block; this.handle=handle;
            this.offset=offset; this.size=size; this.allocationSize=allocationSize;
        }
        public long handle() { synchronized (owner) {
            ensureUsable(); return handle;
        }}
        public long size() { return size; }
        public long memoryOffset() { return offset; }
        public long allocationSize() { return allocationSize; }
        private void ensureUsable() {
            if (closed || scheduled) throw new IllegalStateException("Buffer closed or pending release");
        }

        /** Persistent view, valid until release. Do not retain/use after close or retire. */
        public ByteBuffer map() { synchronized (owner) {
            ensureUsable();
            if ((owner.flags[block.type] & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) == 0)
                throw new IllegalStateException("Memory is not host visible");
            if (size > Integer.MAX_VALUE) throw new IllegalStateException("Use smaller buffers for Java views");
            if (block.mapped == 0) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    var pointer = stack.mallocPointer(1);
                    check(vkMapMemory(owner.device, block.memory, 0, VK_WHOLE_SIZE, 0, pointer), "vkMapMemory");
                    block.mapped = pointer.get(0);
                }
            }
            return MemoryUtil.memByteBuffer(block.mapped + offset, (int) size);
        }}

        /** Flush all writes before queue submission (non-coherent memory). */
        public void flush() { cacheOperation(true); }
        /** Call after GPU completion and before reading non-coherent memory. */
        public void invalidate() { cacheOperation(false); }
        private void cacheOperation(boolean flush) { synchronized (owner) {
            ensureUsable();
            if (block.mapped == 0) throw new IllegalStateException("Buffer is not mapped");
            if ((owner.flags[block.type] & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0) return;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var ranges = VkMappedMemoryRange.calloc(1, stack);
                ranges.get(0).sType$Default().memory(block.memory).offset(0).size(VK_WHOLE_SIZE);
                check(flush ? vkFlushMappedMemoryRanges(owner.device, ranges)
                        : vkInvalidateMappedMemoryRanges(owner.device, ranges), "mapped memory cache operation");
            }
        }}

        /** Value must belong to the allocator's single ordered completion domain. */
        public void retire(long completionValue) { synchronized (owner) {
            ensureUsable();
            owner.deferred.enqueue(completionValue, () -> {
                synchronized (owner) { scheduled = false; owner.release(this); }
            });
            scheduled = true;
        }}
        @Override public void close() { owner.release(this); }
    }

    /** Supply an actually observed fence/timeline value, not a submitted value. */
    public synchronized void collect(long completedValue) { deferred.collect(completedValue); }

    public record Statistics(int liveBuffers, int liveImages, int memoryBlocks,
                             long reservedBytes, long usedBytes, int pendingFrees) {}

    public synchronized Statistics statistics() {
        long reserved = 0, used = 0;
        for (Block block : blocks) { reserved += block.capacity; used += block.ranges.usedBytes(); }
        for (Image image : images) { reserved += image.bytes; used += image.bytes; }
        return new Statistics(active, images.size(), blocks.size() + images.size(), reserved, used,
                deferred.pendingCount());
    }

    /**
     * Creates an ordinary non-disjoint image with dedicated device memory.
     * Caller owns views, layout transitions and synchronization. pNext is unsupported.
     */
    public synchronized Image createImage(VkImageCreateInfo info, int requiredMemoryFlags) {
        if (closed) throw new IllegalStateException("allocator closed");
        Objects.requireNonNull(info);
        if (info.pNext() != 0 || info.flags() != 0 || info.sharingMode() != VK_SHARING_MODE_EXCLUSIVE)
            throw new IllegalArgumentException("Only ordinary exclusive images without pNext/flags supported");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var out = stack.mallocLong(1);
            check(vkCreateImage(device, info, null, out), "vkCreateImage");
            long handle = out.get(0), memory = 0;
            try {
                var req = VkMemoryRequirements.calloc(stack);
                vkGetImageMemoryRequirements(device, handle, req);
                var dedicated = VkMemoryDedicatedAllocateInfo.calloc(stack).sType$Default().image(handle);
                var alloc = VkMemoryAllocateInfo.calloc(stack).sType$Default().pNext(dedicated.address())
                        .allocationSize(req.size()).memoryTypeIndex(selectType(req.memoryTypeBits(), requiredMemoryFlags));
                check(vkAllocateMemory(device, alloc, null, out), "vkAllocateMemory(image)");
                memory = out.get(0);
                check(vkBindImageMemory(device, handle, memory, 0), "vkBindImageMemory");
                Image result = new Image(handle, memory, req.size());
                images.add(result);
                return result;
            } catch (RuntimeException | Error failure) {
                vkDestroyImage(device, handle, null);
                if (memory != 0) vkFreeMemory(device, memory, null);
                throw failure;
            }
        }
    }

    public final class Image implements AutoCloseable {
        private final long handle, memory, bytes;
        private boolean released, scheduled;
        private Image(long handle, long memory, long bytes) {
            this.handle = handle; this.memory = memory; this.bytes = bytes;
        }
        public long handle() { synchronized (VulkanBufferAllocator.this) {
            ensureUsable(); return handle;
        }}
        public long allocationSize() { return bytes; }
        private void ensureUsable() {
            if (released || scheduled) throw new IllegalStateException("Image closed or pending release");
        }
        public void retire(long completionValue) { synchronized (VulkanBufferAllocator.this) {
            ensureUsable();
            deferred.enqueue(completionValue, () -> {
                synchronized (VulkanBufferAllocator.this) { scheduled = false; close(); }
            });
            scheduled = true;
        }}
        /** Destroy dependent views and wait for GPU use before calling. */
        @Override public void close() { synchronized (VulkanBufferAllocator.this) {
            if (released) return;
            ensureUsable();
            vkDestroyImage(device, handle, null);
            vkFreeMemory(device, memory, null);
            released = true;
            images.remove(this);
        }}
    }
}
