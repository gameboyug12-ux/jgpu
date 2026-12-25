package org.jgpu;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
public interface JGPUShader extends AutoCloseable {
    JGPUShader createFromSpirV(ByteBuffer src);
    /** Legacy format: each long encodes two little-endian 32-bit SPIR-V words. */
    JGPUShader createFromSpirV(LongBuffer src);
    JGPUShader createFromWGSL(String path);
    @Override void close();
}
