package org.jgpu;
/** Original spelling retained for source compatibility. */
public interface JGPUPhyisicalDevice extends AutoCloseable {
    JGPUPhyisicalDevice init();
    String getBackend();
    JGPULogicalDevice createLogicalDevice();
    @Override void close();
}
