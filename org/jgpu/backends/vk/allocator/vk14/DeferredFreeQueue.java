package org.jgpu.backends.vk.allocator.vk14;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;

/**
 * Frees actions whose caller-supplied completion value has been observed.
 * Only use values for a single, ordered completion domain. The caller must
 * poll the GPU fence/timeline and supply its actual completed value.
 */
public final class DeferredFreeQueue {
    private record Item(long sequence, long order, Runnable action) implements Comparable<Item> {
        @Override public int compareTo(Item other) {
            int result = Long.compare(sequence, other.sequence);
            return result != 0 ? result : Long.compare(order, other.order);
        }
    }
    private final PriorityQueue<Item> pending = new PriorityQueue<>();
    private long completed = -1;
    private long order;
    private boolean collecting;

    public synchronized void enqueue(long sequence, Runnable action) {
        if (sequence < 0 || sequence <= completed)
            throw new IllegalArgumentException("Sequence is already completed or negative");
        if (order == Long.MAX_VALUE) throw new IllegalStateException("Order overflow");
        pending.add(new Item(sequence, order++, Objects.requireNonNull(action)));
    }

    /** Executes each eligible action once, serialized across collectors. Failed actions are not retried. Actions must not recursively collect or wait for another collector. */
    public synchronized void collect(long value) {
        if (collecting) throw new IllegalStateException("Recursive collect");
        if (value < 0) throw new IllegalArgumentException("Negative completion value");
        List<Runnable> ready = new ArrayList<>();
        if (value < completed) throw new IllegalArgumentException("Completion decreased");
        completed = value;
        while (!pending.isEmpty() && pending.peek().sequence() <= value)
            ready.add(pending.remove().action());
        Throwable first = null;
        collecting = true;
        try {
            for (Runnable action : ready) {
                try { action.run(); }
                catch (RuntimeException | Error e) {
                    if (first == null) first = e;
                    else if (first != e) first.addSuppressed(e);
                }
            }
        } finally { collecting = false; }
        if (first instanceof Error error) throw error;
        if (first instanceof RuntimeException failure) throw failure;
    }
    public synchronized int pendingCount() { return pending.size(); }
}
