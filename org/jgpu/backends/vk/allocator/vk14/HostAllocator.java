package org.jgpu.backends.vk.allocator.vk14;

import static org.lwjgl.system.MemoryUtil.*;

import java.util.HashMap;
import java.util.Map;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkAllocationFunction;
import org.lwjgl.vulkan.VkFreeFunction;
import org.lwjgl.vulkan.VkReallocationFunction;
public final class HostAllocator implements AutoCloseable {

    /**
     * alignedAddress -> originalni malloc pointer i tražena veličina.
     * Pristup mapi zaštićen je zaključavanjem na ovoj instanci.
     */
    private final Map<Long, Allocation> allocations = new HashMap<>();

    private record Allocation(long baseAddress, long size) {}

    private final VkAllocationFunction allocationCallback;
    private final VkReallocationFunction reallocationCallback;
    private final VkFreeFunction freeCallback;
    private final VkAllocationCallbacks callbacks;

    private boolean closed;

    public HostAllocator() {
        allocationCallback = VkAllocationFunction.create(
                (userData, size, alignment, allocationScope) ->
                        allocate(size, alignment)
        );

        reallocationCallback = VkReallocationFunction.create(
                (userData, original, size, alignment, allocationScope) ->
                        reallocate(original, size, alignment)
        );

        freeCallback = VkFreeFunction.create(
                (userData, memory) -> free(memory)
        );

        callbacks = VkAllocationCallbacks.calloc()
                .pfnAllocation(allocationCallback)
                .pfnReallocation(reallocationCallback)
                .pfnFree(freeCallback);
    }

    /**
     * Prosledi rezultat kao pAllocator u Vulkan pozivima.
     *
     * HostAllocator mora ostati otvoren dok Vulkan objekti
     * koriste ove callbackove.
     */
    public synchronized VkAllocationCallbacks callbacks() {
        ensureOpen();
        return callbacks;
    }

    private synchronized long allocate(long size, long alignment) {
        // Callback ne sme propagirati Java izuzetak kroz native granicu.
        try {
            if (closed || size <= 0 || alignment <= 0) {
                return NULL;
            }

            // Vulkan alignment treba da bude stepen dvojke.
            if ((alignment & (alignment - 1)) != 0) {
                return NULL;
            }

            // Proveri overflow pre računanja dodatnog prostora.
            if (size > Long.MAX_VALUE - (alignment - 1)) {
                return NULL;
            }

            long total = size + alignment - 1;
            long base = nmemAlloc(total);

            if (base == NULL) {
                return NULL;
            }

            long aligned = (base + alignment - 1) & -alignment;

            try {
                allocations.put(aligned, new Allocation(base, size));
                return aligned;
            } catch (Throwable failure) {
                nmemFree(base);
                return NULL;
            }

        } catch (Throwable failure) {
            return NULL;
        }
    }

    private synchronized long reallocate(
            long original,
            long size,
            long alignment
    ) {
        try {
            if (closed) {
                return NULL;
            }

            if (original == NULL) {
                return size == 0 ? NULL : allocate(size, alignment);
            }

            if (size == 0) {
                free(original);
                return NULL;
            }

            Allocation old = allocations.get(original);

            if (old == null) {
                return NULL;
            }

            long replacement = allocate(size, alignment);

            if (replacement == NULL) {
                // Vulkan zahteva da stara alokacija ostane validna
                // ako realokacija nije uspela.
                return NULL;
            }

            try {
                memCopy(original, replacement, Math.min(old.size(), size));
            } catch (Throwable failure) {
                free(replacement);
                return NULL;
            }
            free(original);

            return replacement;

        } catch (Throwable failure) {
            return NULL;
        }
    }

    private synchronized void free(long address) {
        // pfnFree mora bezbedno da prihvati NULL.
        if (address == NULL) {
            return;
        }

        try {
            Allocation allocation = allocations.remove(address);

            if (allocation != null) {
                nmemFree(allocation.baseAddress());
            }
        } catch (Throwable failure) {
            // Ne propagiraj Java izuzetak kroz native callback.
        }
    }

    public synchronized int liveAllocationCount() {
        return allocations.size();
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("HostAllocator je zatvoren");
        }
    }

    /**
     * Pozvati tek nakon što su uništeni svi Vulkan objekti koji
     * koriste ove callbackove i kada nema poziva u toku.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }

        if (!allocations.isEmpty()) {
            throw new IllegalStateException(
                    "HostAllocator ima preostale alokacije: "
                            + allocations.size()
            );
        }

        closed = true;

        callbacks.free();
        allocationCallback.free();
        reallocationCallback.free();
        freeCallback.free();
    }
}
