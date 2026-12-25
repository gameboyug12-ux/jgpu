package org.jgpu.extentions.javax;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.jgpu.backends.vk.impl.vk14.VK14LogicalDevice;
import org.jgpu.backends.vk.impl.vk14.VK14Texture;

/** Java ImageIO helpers for decoding PNG/JPEG and other installed formats. */
public final class JgpuJavax {
    private JgpuJavax(){}
    public static VK14Texture loadTexture(VK14LogicalDevice device,Path file) throws IOException {
        BufferedImage image=ImageIO.read(file.toFile());
        if(image==null) throw new IOException("Unsupported image: "+file);
        return device.createTexture(image.getWidth(),image.getHeight(),rgba(image));
    }
    public static ByteBuffer rgba(BufferedImage image) {
        ByteBuffer out=ByteBuffer.allocate(Math.multiplyExact(Math.multiplyExact(image.getWidth(),image.getHeight()),4));
        for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++) {
            int argb=image.getRGB(x,y);
            out.put((byte)(argb>>>16)).put((byte)(argb>>>8)).put((byte)argb).put((byte)(argb>>>24));
        }
        return out.flip();
    }
}
