package org.jgpu.backends.vk.impl.vk14;

import org.jgpu.JGPUTexture;
import org.jgpu.backends.vk.allocator.vk14.VulkanBufferAllocator;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import java.nio.ByteBuffer;
import java.util.Objects;
import static org.lwjgl.vulkan.VK10.*;
import static org.jgpu.backends.vk.impl.vk14.VK14CtxJGPU.check;

/** A one-mip RGBA8 image uploaded through a staging buffer and shader-readable view. */
public final class VK14Texture implements JGPUTexture {
    private final VK14LogicalDevice owner;
    private final VulkanBufferAllocator.Image image;
    private final int width,height;
    private final long view,sampler;
    private boolean closed;
    private VK14Texture(VK14LogicalDevice owner,VulkanBufferAllocator.Image image,int width,int height,long view,long sampler) {
        this.owner=owner; this.image=image; this.width=width; this.height=height; this.view=view; this.sampler=sampler;
    }
    static VK14Texture upload(VK14LogicalDevice owner,int width,int height,ByteBuffer rgba) {
        Objects.requireNonNull(rgba);
        if(width<=0 || height<=0 || Math.multiplyExact(Math.multiplyExact((long)width,height),4)!=rgba.remaining())
            throw new IllegalArgumentException("Expected exactly width * height * 4 bytes");
        var allocator=owner.allocator();
        try(MemoryStack stack=MemoryStack.stackPush()) {
            var props=VkPhysicalDeviceProperties.calloc(stack); vkGetPhysicalDeviceProperties(owner.physical.handle(),props);
            if(width>props.limits().maxImageDimension2D() || height>props.limits().maxImageDimension2D())
                throw new IllegalArgumentException("Texture exceeds device limits");
            var ci=VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM).mipLevels(1).arrayLayers(1).samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL).usage(VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            ci.extent().set(width,height,1);
            var image=allocator.createImage(ci,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            long view=0,sampler=0;
            try(var staging=allocator.createBuffer(rgba.remaining(),VK_BUFFER_USAGE_TRANSFER_SRC_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) {
                staging.map().put(rgba.duplicate()); staging.flush();
                owner.submitImmediate(cmd -> {
                    try(MemoryStack s=MemoryStack.stackPush()) {
                        var barrier=VkImageMemoryBarrier.calloc(1,s);
                        var b=barrier.get(0).sType$Default().image(image.handle()).srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                                .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                        b.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1);
                        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,null,null,barrier);
                        var region=VkBufferImageCopy.calloc(1,s);
                        region.get(0).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT,0,0,1);
                        region.get(0).imageExtent().set(width,height,1);
                        vkCmdCopyBufferToImage(cmd,staging.handle(),image.handle(),VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,region);
                        b.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                            .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,0,null,null,barrier);
                    }
                });
                var out=stack.mallocLong(1);
                var vi=VkImageViewCreateInfo.calloc(stack).sType$Default().image(image.handle()).viewType(VK_IMAGE_VIEW_TYPE_2D).format(VK_FORMAT_R8G8B8A8_UNORM);
                vi.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1);
                check(vkCreateImageView(owner.handle(),vi,null,out),"vkCreateImageView"); view=out.get(0);
                var si=VkSamplerCreateInfo.calloc(stack).sType$Default().magFilter(VK_FILTER_NEAREST).minFilter(VK_FILTER_NEAREST)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST).addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_REPEAT).addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT);
                check(vkCreateSampler(owner.handle(),si,null,out),"vkCreateSampler"); sampler=out.get(0);
                return new VK14Texture(owner,image,width,height,view,sampler);
            } catch(RuntimeException|Error e) {
                if(sampler!=0) vkDestroySampler(owner.handle(),sampler,null);
                if(view!=0) vkDestroyImageView(owner.handle(),view,null);
                image.close(); throw e;
            }
        }
    }
    private void ensureOpen(){ if(closed) throw new IllegalStateException("Texture closed"); }
    public int width(){return width;}
    public int height(){return height;}
    public long handle(){synchronized(owner.context){ensureOpen();return image.handle();}}
    public long view(){synchronized(owner.context){ensureOpen();return view;}}
    public long sampler(){synchronized(owner.context){ensureOpen();return sampler;}}
    /** Caller must ensure externally submitted work no longer references the texture. */
    @Override public void close(){synchronized(owner.context){
        if(closed)return;
        vkDestroySampler(owner.handle(),sampler,null);vkDestroyImageView(owner.handle(),view,null);
        image.close();closed=true;
    }}
}
