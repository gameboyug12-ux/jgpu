package org.jgpu.backends.vk.allocator.vk14;

import java.util.Map;
import java.util.TreeMap;

/**
 * Thread-safe first-fit allocator of byte ranges in one block.
 * Tracks offsets only; VulkanBufferAllocator owns the actual VkDeviceMemory.
 * Callers must ensure GPU completion before freeing a range.
 */
public final class BlockAllocator {
    public static final long DEFAULT_CAPACITY = 4L * 1024 * 1024;
    private final long capacity;
    private final TreeMap<Long, Long> freeRanges = new TreeMap<>();
    private final TreeMap<Long, Long> allocations = new TreeMap<>();
    private long usedBytes;

    public BlockAllocator() { this(DEFAULT_CAPACITY); }

    public BlockAllocator(long capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        freeRanges.put(0L, capacity);
    }

    /** Returns an unaligned offset, or -1 if no range fits. */
    public long allocate(long size) { return allocate(size, 1); }

    /**
     * Returns a block-relative offset, or -1 if no contiguous range fits.
     * Alignment must be a positive power of two. Padding remains reusable.
     */
    public synchronized long allocate(long size, long alignment) {
        if (size <= 0) throw new IllegalArgumentException("size must be positive");
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0)
            throw new IllegalArgumentException("alignment must be a positive power of two");
        for (Map.Entry<Long, Long> range : freeRanges.entrySet()) {
            long start = range.getKey(), length = range.getValue();
            long padding = (-start) & (alignment - 1);
            // Subtract before adding to avoid overflow near Long.MAX_VALUE.
            if (padding > length || size > length - padding) continue;
            long offset = start + padding;
            long end = offset + size;
            long remaining = length - padding - size;
            freeRanges.remove(start);
            if (padding != 0) freeRanges.put(start, padding);
            if (remaining != 0) freeRanges.put(end, remaining);
            allocations.put(offset, size);
            usedBytes += size;
            return offset;
        }
        return -1;
    }

    /** Frees an exact allocation start; unknown offsets and double frees fail. */
    public synchronized void free(long offset) {
        Long size = allocations.remove(offset);
        if (size == null) throw new IllegalArgumentException("No allocation at offset " + offset);
        usedBytes -= size;
        long start = offset, length = size;
        Map.Entry<Long, Long> previous = freeRanges.lowerEntry(start);
        if (previous != null && previous.getKey() + previous.getValue() == start) {
            start = previous.getKey();
            length += previous.getValue();
            freeRanges.remove(previous.getKey());
        }
        Map.Entry<Long, Long> next = freeRanges.ceilingEntry(start);
        if (next != null && start + length == next.getKey()) {
            length += next.getValue();
            freeRanges.remove(next.getKey());
        }
        freeRanges.put(start, length);
    }

    public long capacity() { return capacity; }
    public synchronized long usedBytes() { return usedBytes; }
    public synchronized long freeBytes() { return capacity - usedBytes; }
    public synchronized int allocationCount() { return allocations.size(); }

    /** Largest contiguous free range, before request alignment is applied. */
    public synchronized long largestFreeRange() {
        long largest = 0;
        for (long length : freeRanges.values()) largest = Math.max(largest, length);
        return largest;
    }
}
