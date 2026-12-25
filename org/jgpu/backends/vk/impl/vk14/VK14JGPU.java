package org.jgpu.backends.vk.impl.vk14;
import org.jgpu.JGPU;
public final class VK14JGPU implements JGPU {
    private VK14CtxJGPU context;
    private boolean closed;
    @Override public synchronized VK14CtxJGPU initvk(int ver) {
        if (closed || context != null) throw new IllegalStateException("JGPU closed or already initialized");
        return context = new VK14CtxJGPU(ver);
    }
    @Override public synchronized void close() {
        if (closed) return;
        if (context != null) context.close();
        closed = true;
    }
}
