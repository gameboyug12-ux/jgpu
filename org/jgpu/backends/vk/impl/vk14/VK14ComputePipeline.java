package org.jgpu.backends.vk.impl.vk14;

import java.util.Objects;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.jgpu.backends.vk.impl.vk14.VK14CtxJGPU.check;

/** Compute pipeline without descriptor sets or push constants. Use raw Vulkan for advanced layouts. */
public final class VK14ComputePipeline implements AutoCloseable {
    private final VK14LogicalDevice owner;
    private final long layout,pipeline;
    private boolean closed;
    VK14ComputePipeline(VK14LogicalDevice owner,VK14Shader shader,String entry) {
        this.owner=owner; Objects.requireNonNull(entry);
        if (entry.isBlank() || entry.indexOf(0)>=0) throw new IllegalArgumentException("Invalid entry point");
        try (MemoryStack stack=MemoryStack.stackPush()) {
            var out=stack.mallocLong(1);
            check(vkCreatePipelineLayout(owner.handle(),VkPipelineLayoutCreateInfo.calloc(stack).sType$Default(),null,out),"vkCreatePipelineLayout");
            layout=out.get(0);
            try {
                var infos=VkComputePipelineCreateInfo.calloc(1,stack);
                infos.get(0).sType$Default().layout(layout).basePipelineIndex(-1);
                infos.get(0).stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(shader.handle()).pName(stack.UTF8(entry));
                check(vkCreateComputePipelines(owner.handle(),0,infos,null,out),"vkCreateComputePipelines");
                pipeline=out.get(0);
            } catch (RuntimeException | Error e) { vkDestroyPipelineLayout(owner.handle(),layout,null); throw e; }
        }
    }
    /** Synchronous dispatch; shader cannot require descriptor bindings with this layout. */
    public void dispatch(int x,int y,int z) { synchronized(owner.context) {
        if(closed) throw new IllegalStateException("Pipeline closed");
        try (MemoryStack stack=MemoryStack.stackPush()) {
            var props=VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(owner.physical.handle(),props);
            if(x<=0 || y<=0 || z<=0 || x>props.limits().maxComputeWorkGroupCount(0)
                    || y>props.limits().maxComputeWorkGroupCount(1) || z>props.limits().maxComputeWorkGroupCount(2))
                throw new IllegalArgumentException("Dispatch exceeds device workgroup limits");
        }
        owner.submitImmediate(cmd -> { vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pipeline); vkCmdDispatch(cmd,x,y,z); });
    }}
    @Override public void close() { synchronized(owner.context) {
        if(closed) return;
        vkDestroyPipeline(owner.handle(),pipeline,null); vkDestroyPipelineLayout(owner.handle(),layout,null);
        closed=true; owner.releasePipeline(this);
    }}
}
