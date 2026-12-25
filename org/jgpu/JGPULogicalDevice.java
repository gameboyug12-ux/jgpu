package org.jgpu;
public interface JGPULogicalDevice extends AutoCloseable {
    JGPUPhyisicalDevice getDeviceP();
    /** Selects a shader module for subsequent pipeline creation; not a command-buffer bind. */
    void BindShader(JGPUShader arg);
    @Override void close();
}
