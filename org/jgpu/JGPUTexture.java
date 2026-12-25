package org.jgpu;
public interface JGPUTexture extends AutoCloseable {
    int width();
    int height();
    long handle();
    @Override void close();
}
