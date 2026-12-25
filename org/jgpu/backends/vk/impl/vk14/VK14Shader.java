package org.jgpu.backends.vk.impl.vk14;

import org.jgpu.JGPUShader;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import java.nio.*;
import java.nio.file.Path;
import java.util.Objects;
import static org.lwjgl.vulkan.VK10.*;
import static org.jgpu.backends.vk.impl.vk14.VK14CtxJGPU.check;

public final class VK14Shader implements JGPUShader {
    /** Provide a real WGSL-to-SPIR-V compiler (e.g. a Naga integration). */
    @FunctionalInterface public interface WgslCompiler { ByteBuffer compile(Path path); }
    private final VK14LogicalDevice owner;
    private long module;
    private boolean closed;
    VK14Shader(VK14LogicalDevice owner) { this.owner=owner; }
    public long handle() { synchronized(owner.context) {
        owner.ensureOpen(); if(closed || module==0) throw new IllegalStateException("Shader not initialized"); return module;
    }}
    @Override public VK14Shader createFromSpirV(ByteBuffer src) { synchronized(owner.context) {
        owner.ensureOpen(); Objects.requireNonNull(src);
        if(closed || module!=0) throw new IllegalStateException("Shader closed or already initialized");
        ByteBuffer input=src.slice().order(ByteOrder.LITTLE_ENDIAN);
        if(input.remaining()<20 || input.remaining()%4!=0 || input.getInt(0)!=0x07230203)
            throw new IllegalArgumentException("Expected little-endian SPIR-V words with valid magic/header");
        ByteBuffer nativeCode=MemoryUtil.memAlloc(input.remaining()).order(ByteOrder.nativeOrder());
        try (MemoryStack stack=MemoryStack.stackPush()) {
            while(input.hasRemaining()) nativeCode.putInt(input.getInt());
            nativeCode.flip();
            var info=VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(nativeCode);
            var out=stack.mallocLong(1);
            check(vkCreateShaderModule(owner.handle(),info,null,out),"vkCreateShaderModule");
            module=out.get(0); return this;
        } finally { MemoryUtil.memFree(nativeCode); }
    }}
    @Override public VK14Shader createFromSpirV(LongBuffer src) {
        LongBuffer longs=src.duplicate();
        ByteBuffer words=ByteBuffer.allocate(Math.multiplyExact(longs.remaining(),8)).order(ByteOrder.LITTLE_ENDIAN);
        while(longs.hasRemaining()) words.putLong(longs.get());
        return createFromSpirV(words.flip());
    }
    @Override public VK14Shader createFromWGSL(String path) { synchronized(owner.context) {
        owner.ensureOpen();
        var compiler=owner.wgslCompiler();
        if (compiler==null) throw new UnsupportedOperationException("Register a WGSL compiler via setWgslCompiler");
        return createFromSpirV(compiler.compile(Path.of(path)));
    }}
    @Override public void close() { synchronized(owner.context) {
        if(closed) return;
        if(module!=0) vkDestroyShaderModule(owner.handle(),module,null);
        module=0; closed=true; owner.releaseShader(this);
    }}
}
