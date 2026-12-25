package org.jgpu.tests;

import java.nio.*;
import org.jgpu.backends.vk.impl.vk14.*;
import org.jgpu.backends.vk.allocator.vk14.CmdBuffer;
import static org.lwjgl.vulkan.VK10.*;

public final class VulkanSmoke {
    // Minimal valid no-op compute shader, SPIR-V 1.0: main() with LocalSize 1,1,1.
    static ByteBuffer shader(){
        int[] words={0x07230203,0x00010000,0,5,0,0x00020011,1,0x0003000e,0,1,
           0x0005000f,5,3,0x6e69616d,0,0x00060010,3,17,1,1,1,
           0x00020013,1,0x00030021,2,1,0x00050036,1,3,0,2,
           0x000200f8,4,0x000100fd,0x00010038};
        var out=ByteBuffer.allocate(words.length*4).order(ByteOrder.LITTLE_ENDIAN);
        for(int word:words)out.putInt(word);return out.flip();
    }
    public static void main(String[] args) {
        int version=args.length==0?12:Integer.parseInt(args[0]);
        try(var gpu=new VK14JGPU();var ctx=gpu.initvk(version);var physical=ctx.initdevice();var device=physical.createLogicalDevice()){
            System.out.println(physical.name()+" / "+physical.getBackend());
            var allocator=device.allocator();
            try(var source=allocator.createBuffer(16,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
                var destination=allocator.createBuffer(16,VK_BUFFER_USAGE_TRANSFER_DST_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) {
                source.map().order(ByteOrder.nativeOrder()).putInt(0x12345678);source.flush();
                device.submitImmediate(cmd->CmdBuffer.copy(cmd,source.handle(),destination.handle(),0,0,16));
                var mapped=destination.map().order(ByteOrder.nativeOrder());destination.invalidate();
                UnitChecks.check(mapped.getInt(0)==0x12345678,"Vulkan copy/readback");
            }
            try(var tex=device.createTexture(1,1,ByteBuffer.wrap(new byte[]{1,2,3,4}))) {
                UnitChecks.check(tex.handle()!=0 && tex.view()!=0 && tex.sampler()!=0,"texture upload");
            }
            try(var shader=device.loadShader(shader());var pipeline=device.createComputePipeline(shader,"main")){
                device.BindShader(shader);pipeline.dispatch(1,1,1);
            }
            var deferred=allocator.createBuffer(64,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
            deferred.retire(1);allocator.collect(1);
            allocator.trim();
            UnitChecks.check(allocator.statistics().liveBuffers()==0 && allocator.statistics().liveImages()==0 && allocator.statistics().reservedBytes()==0,"resource cleanup");
            System.out.println("PASS: Vulkan buffer copy, texture, compute dispatch, deferred free");
        }
    }
}
