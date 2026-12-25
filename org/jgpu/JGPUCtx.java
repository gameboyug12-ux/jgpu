package org.jgpu;
public interface JGPUCtx extends AutoCloseable {
    JGPUPhyisicalDevice initdevice();
    @Override void close();
}
