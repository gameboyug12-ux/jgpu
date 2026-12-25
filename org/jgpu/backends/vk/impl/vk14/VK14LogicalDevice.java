package org.jgpu.backends.vk.impl.vk14;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.function.Consumer;
import org.jgpu.*;
import org.jgpu.backends.vk.allocator.vk14.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.jgpu.backends.vk.impl.vk14.VK14CtxJGPU.check;

/** Owns a graphics/compute queue, command pool and buffer/image allocator. */
public final class VK14LogicalDevice implements JGPULogicalDevice {
    final VK14PhisicalDevice physical;
    final VK14CtxJGPU context;
    private final VkDevice device;
    private final VkQueue queue;
    private final long pool;
    private final VulkanBufferAllocator allocator;
    private final Set<VK14Shader> shaders = new HashSet<>();
    private final Set<VK14ComputePipeline> pipelines = new HashSet<>();
    private VK14Shader selected;
    private boolean closed, recording;
    private VK14Shader.WgslCompiler compiler;

    VK14LogicalDevice(VK14PhisicalDevice physical) {
        this.physical=physical; context=physical.context;
        try (MemoryStack stack=MemoryStack.stackPush()) {
            var q=VkDeviceQueueCreateInfo.calloc(1,stack);
            q.get(0).sType$Default().queueFamilyIndex(physical.queueFamily()).pQueuePriorities(stack.floats(1));
            var info=VkDeviceCreateInfo.calloc(stack).sType$Default().pQueueCreateInfos(q);
            var out=stack.mallocPointer(1);
            check(vkCreateDevice(physical.handle(),info,null,out),"vkCreateDevice");
            device=new VkDevice(out.get(0),physical.handle(),info,context.version());
            long createdPool=0;
            try {
                vkGetDeviceQueue(device,physical.queueFamily(),0,out);
                queue=new VkQueue(out.get(0),device);
                createdPool=CmdBuffer.createPool(device,physical.queueFamily());
                pool=createdPool;
                allocator=new VulkanBufferAllocator(physical.handle(),device);
            } catch (RuntimeException | Error e) {
                if (createdPool!=0) CmdBuffer.destroyPool(device,createdPool);
                vkDestroyDevice(device,null); throw e;
            }
        }
    }
    @Override public VK14PhisicalDevice getDeviceP() { return physical; }
    public VkDevice handle() { synchronized(context) { ensureOpen(); return device; } }
    public VulkanBufferAllocator allocator() { synchronized(context) { ensureOpen(); return allocator; } }
    public VK14Shader newShader() { synchronized(context) {
        ensureOpen(); var shader=new VK14Shader(this); shaders.add(shader); return shader;
    }}
    public VK14Shader loadShader(ByteBuffer spirv) { synchronized(context) {
        var shader=newShader();
        try { return shader.createFromSpirV(spirv); }
        catch (RuntimeException | Error e) { shader.close(); throw e; }
    }}
    public void setWgslCompiler(VK14Shader.WgslCompiler compiler) { synchronized(context) {
        ensureOpen(); this.compiler=compiler;
    }}
    VK14Shader.WgslCompiler wgslCompiler() { return compiler; }
    @Override public void BindShader(JGPUShader arg) { synchronized(context) {
        ensureOpen(); if (!(arg instanceof VK14Shader shader) || !shaders.contains(shader))
            throw new IllegalArgumentException("Shader belongs to another device");
        shader.handle(); selected=shader;
    }}
    public VK14Shader selectedShader() { synchronized(context) { ensureOpen(); return selected; }}
    void releaseShader(VK14Shader shader) { shaders.remove(shader); if(selected==shader) selected=null; }
    public VK14ComputePipeline createComputePipeline(VK14Shader shader, String entryPoint) { synchronized(context) {
        ensureOpen();
        if (!shaders.contains(shader)) throw new IllegalArgumentException("Foreign shader");
        var pipeline=new VK14ComputePipeline(this,shader,entryPoint); pipelines.add(pipeline); return pipeline;
    }}
    void releasePipeline(VK14ComputePipeline pipeline) { pipelines.remove(pipeline); }
    public VK14Texture createTexture(int width,int height,ByteBuffer rgba) {
        synchronized(context) { ensureOpen(); return VK14Texture.upload(this,width,height,rgba); }
    }
    /**
     * Records and synchronously executes one command buffer. Queue/pool access is serialized.
     * Callback may record commands, but must not submit, close device or recursively submit.
     * Raw Vulkan commands must provide their own memory barriers.
     */
    public void submitImmediate(Consumer<VkCommandBuffer> record) { synchronized(context) {
        ensureOpen(); Objects.requireNonNull(record);
        if (recording) throw new IllegalStateException("Nested submissions are unsupported");
        recording=true;
        try (MemoryStack stack=MemoryStack.stackPush()) {
            var command=CmdBuffer.allocate(device,pool);
            long fence=0;
            boolean submitted=false, completed=false;
            try {
                CmdBuffer.begin(command); record.accept(command); CmdBuffer.end(command);
                var out=stack.mallocLong(1);
                check(vkCreateFence(device,VkFenceCreateInfo.calloc(stack).sType$Default(),null,out),"vkCreateFence");
                fence=out.get(0);
                CmdBuffer.submit(queue,command,fence); submitted=true;
                check(vkWaitForFences(device,fence,true,-1L),"vkWaitForFences");
                completed=true;
            } finally {
                if (submitted && !completed) vkDeviceWaitIdle(device);
                if (fence!=0) vkDestroyFence(device,fence,null);
                CmdBuffer.free(device,pool,command);
            }
        } finally { recording=false; }
    }}
    public void waitIdle() { synchronized(context) { ensureOpen(); check(vkDeviceWaitIdle(device),"vkDeviceWaitIdle"); }}
    boolean isClosed() { return closed; }
    void ensureOpen() { physical.ensureOpen(); if(closed) throw new IllegalStateException("Logical device closed"); }
    @Override public void close() { synchronized(context) {
        if(closed) return;
        if(recording) throw new IllegalStateException("Cannot close during recording");
        if(!shaders.isEmpty() || !pipelines.isEmpty()) throw new IllegalStateException("Close shaders and pipelines first");
        check(vkDeviceWaitIdle(device),"vkDeviceWaitIdle");
        allocator.close();
        CmdBuffer.destroyPool(device,pool);
        vkDestroyDevice(device,null); closed=true;
    }}
}
