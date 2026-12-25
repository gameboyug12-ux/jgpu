package org.jgpu.model;

import com.google.gson.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.net.URI;
import java.util.*;
import org.jgpu.JGPULogicalDevice;
import org.jgpu.backends.vk.impl.vk14.VK14LogicalDevice;
import org.jgpu.backends.vk.allocator.vk14.VulkanBufferAllocator;
import static org.lwjgl.vulkan.VK10.*;

/** Loads glTF 2.0/GLB metadata and binary buffers; rendering/material interpretation is caller-owned. */
public final class ModelglTF {
    private final JsonObject document;
    private final List<byte[]> buffers;
    public ModelglTF(String filePath) {
        try {
            Path file=Path.of(filePath).toRealPath();
            byte[] data=Files.readAllBytes(file);
            byte[] bin=null;
            String json;
            if(data.length>=4 && ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt()==0x46546C67) {
                ByteBuffer glb=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                if(data.length<20 || glb.getInt(4)!=2 || glb.getInt(8)!=data.length)
                    throw new IllegalArgumentException("Invalid GLB header");
                glb.position(12);
                json=null;
                while(glb.hasRemaining()) {
                    if(glb.remaining()<8) throw new IllegalArgumentException("Truncated GLB chunk");
                    int len=glb.getInt(),type=glb.getInt();
                    if(len<0 || len%4!=0 || len>glb.remaining()) throw new IllegalArgumentException("Invalid GLB chunk");
                    byte[] chunk=new byte[len]; glb.get(chunk);
                    if(json==null && type!=0x4E4F534A) throw new IllegalArgumentException("Missing first JSON chunk");
                    if(type==0x4E4F534A) {
                        if(json!=null) throw new IllegalArgumentException("Duplicate JSON chunk");
                        json=new String(chunk,StandardCharsets.UTF_8);
                    } else if(type==0x004E4942) {
                        if(bin!=null) throw new IllegalArgumentException("Duplicate BIN chunk");
                        bin=chunk;
                    }
                }
                if(json==null) throw new IllegalArgumentException("GLB missing JSON chunk");
            } else json=new String(data,StandardCharsets.UTF_8);
            document=JsonParser.parseString(json).getAsJsonObject();
            if(!"2.0".equals(document.getAsJsonObject("asset").get("version").getAsString()))
                throw new IllegalArgumentException("Only glTF 2.0 supported");
            ArrayList<byte[]> loaded=new ArrayList<>();
            if(document.has("buffers")) for(JsonElement item:document.getAsJsonArray("buffers")) {
                var b=item.getAsJsonObject(); int size=b.get("byteLength").getAsInt();
                if(size<=0) throw new IllegalArgumentException("Invalid glTF buffer length");
                byte[] bytes;
                if(!b.has("uri")) {
                    if(loaded.size()!=0 || bin==null) throw new IllegalArgumentException("GLB BIN chunk missing");
                    bytes=bin;
                } else bytes=readUri(file.getParent(),b.get("uri").getAsString());
                if(bytes.length<size) throw new IllegalArgumentException("Truncated glTF buffer");
                loaded.add(Arrays.copyOf(bytes,size));
            }
            buffers=List.copyOf(loaded);
            validateBufferViews();
        } catch(IOException e) { throw new UncheckedIOException("Cannot load glTF",e); }
    }
    private static byte[] readUri(Path root,String value) throws IOException {
        if(value.startsWith("data:")) {
            int comma=value.indexOf(',');
            if(comma<0 || !value.substring(0,comma).endsWith(";base64"))
                throw new IllegalArgumentException("Only base64 data URIs supported");
            return Base64.getDecoder().decode(value.substring(comma+1));
        }
        URI uri=URI.create(value);
        if(uri.isAbsolute() || uri.getAuthority()!=null || uri.getQuery()!=null || uri.getFragment()!=null)
            throw new IllegalArgumentException("Only local model-relative buffer URIs supported");
        Path p=root.resolve(uri.getPath()).normalize();
        if(!p.startsWith(root)) throw new IllegalArgumentException("Buffer outside model directory");
        p=p.toRealPath();
        if(!p.startsWith(root)) throw new IllegalArgumentException("Buffer symlink outside model directory");
        return Files.readAllBytes(p);
    }
    private void validateBufferViews() {
        if(!document.has("bufferViews")) return;
        for(JsonElement item:document.getAsJsonArray("bufferViews")) {
            var view=item.getAsJsonObject();
            int index=view.get("buffer").getAsInt();
            int offset=view.has("byteOffset")?view.get("byteOffset").getAsInt():0;
            int length=view.get("byteLength").getAsInt();
            if(index<0 || index>=buffers.size() || offset<0 || length<=0 || (long)offset+length>buffers.get(index).length)
                throw new IllegalArgumentException("Invalid glTF bufferView range");
        }
    }
    public JsonObject document(){return document.deepCopy();}
    public int bufferCount(){return buffers.size();}
    public ByteBuffer buffer(int index){return ByteBuffer.wrap(buffers.get(index)).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);}
    /** Upload raw glTF buffers using host visible Vulkan memory. BufferViews retain their JSON offsets. */
    public BoundModel bindGPU(JGPULogicalDevice device){
        if(!(device instanceof VK14LogicalDevice vk)) throw new IllegalArgumentException("Unsupported backend");
        var result=new ArrayList<VulkanBufferAllocator.Buffer>();
        try {
            for(byte[] bytes:buffers) {
                var b=vk.allocator().createBuffer(bytes.length,VK_BUFFER_USAGE_VERTEX_BUFFER_BIT|VK_BUFFER_USAGE_INDEX_BUFFER_BIT
                        |VK_BUFFER_USAGE_TRANSFER_SRC_BIT|VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
                result.add(b); b.map().put(bytes); b.flush();
            }
            return new BoundModel(result);
        } catch(RuntimeException|Error e) { for(var b:result) b.close(); throw e; }
    }
    public static final class BoundModel implements AutoCloseable {
        private final List<VulkanBufferAllocator.Buffer> buffers;
        private boolean closed;
        private BoundModel(List<VulkanBufferAllocator.Buffer> buffers){this.buffers=List.copyOf(buffers);}
        public synchronized long bufferHandle(int index){if(closed)throw new IllegalStateException("Model closed");return buffers.get(index).handle();}
        public int bufferCount(){return buffers.size();}
        /** All GPU references must be finished before closing. */
        @Override public synchronized void close(){if(closed)return;for(var b:buffers)b.close();closed=true;}
    }
}
