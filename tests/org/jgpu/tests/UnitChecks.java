package org.jgpu.tests;

import java.awt.image.BufferedImage;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.jgpu.backends.vk.allocator.vk14.*;
import org.jgpu.extentions.javax.JgpuJavax;
import org.jgpu.model.ModelglTF;
import static org.lwjgl.system.MemoryUtil.*;

public final class UnitChecks {
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static void fails(Class<? extends Throwable> type,Runnable work){
        try{work.run();}catch(Throwable e){if(type.isInstance(e))return;throw new AssertionError("Unexpected exception",e);}
        throw new AssertionError("Expected "+type);
    }
    static void allocator() throws Exception {
        var a=new BlockAllocator(1024);
        long one=a.allocate(3),two=a.allocate(16,64);
        check(one==0 && two==64,"alignment");
        check(a.usedBytes()==19 && a.freeBytes()==1005,"accounting");
        check(a.allocate(1024)==-1,"exhaustion");
        fails(IllegalArgumentException.class,()->a.allocate(1,3));
        a.free(one); a.free(two);
        check(a.largestFreeRange()==1024,"coalescing");
        fails(IllegalArgumentException.class,()->a.free(two));
        var big=new BlockAllocator(Long.MAX_VALUE);
        check(big.allocate(Long.MAX_VALUE-1)==0,"large allocation");
        check(big.allocate(1,8)==-1,"overflow-safe alignment");
        check(big.allocate(1,1)==Long.MAX_VALUE-1,"last byte");
        var shared=new BlockAllocator();
        Set<Long> live=ConcurrentHashMap.newKeySet();
        try(ExecutorScope pool=new ExecutorScope(8)) {
            List<Future<?>> futures=new ArrayList<>();
            for(int t=0;t<8;t++) futures.add(pool.executor.submit(()->{
                for(int i=0;i<3000;i++){
                    long offset=shared.allocate(127,256);
                    check(offset>=0 && offset%256==0 && live.add(offset),"overlapping allocation");
                    check(live.remove(offset),"missing allocation");
                    shared.free(offset);
                }
            }));
            for(var future:futures)future.get();
        }
        check(shared.usedBytes()==0 && shared.largestFreeRange()==BlockAllocator.DEFAULT_CAPACITY,"concurrent coalescing");
    }
    static final class ExecutorScope implements AutoCloseable {
        final ExecutorService executor;
        ExecutorScope(int threads){executor=Executors.newFixedThreadPool(threads);}
        @Override public void close(){executor.shutdownNow();}
    }
    static void deferred(){
        var q=new DeferredFreeQueue(); var order=new ArrayList<Integer>();
        q.enqueue(3,()->order.add(3));q.enqueue(1,()->order.add(1));q.enqueue(3,()->order.add(4));
        q.collect(2); check(order.equals(List.of(1)),"early free");
        q.collect(3); check(order.equals(List.of(1,3,4)),"completion ordering");
        fails(IllegalArgumentException.class,()->q.collect(2));
        fails(IllegalArgumentException.class,()->q.enqueue(3,()->{}));
        q.enqueue(4,()->{throw new IllegalStateException("test");});
        q.enqueue(4,()->order.add(5));
        fails(IllegalStateException.class,()->q.collect(4));
        check(q.pendingCount()==0 && order.contains(5),"failed action isolation");
    }
    static void host(){
        try(var h=new HostAllocator()){
            var cb=h.callbacks();
            long ptr=cb.pfnAllocation().invoke(0,32,64,0);
            check(ptr!=0 && ptr%64==0,"native aligned allocation");
            memPutInt(ptr,0x01020304);
            long replacement=cb.pfnReallocation().invoke(0,ptr,128,128,0);
            check(replacement!=0 && replacement%128==0 && memGetInt(replacement)==0x01020304,"native reallocation");
            check(h.liveAllocationCount()==1,"native tracking");
            fails(IllegalStateException.class,h::close);
            cb.pfnFree().invoke(0,replacement);
            check(h.liveAllocationCount()==0,"native free");
        }
    }
    static void models() throws Exception {
        Path dir=Files.createTempDirectory("jgpu-model");
        try {
            var file=dir.resolve("test.gltf");
            String json="{\"asset\":{\"version\":\"2.0\"},\"buffers\":[{\"byteLength\":4,\"uri\":\"data:application/octet-stream;base64,AQIDBA==\"}],\"bufferViews\":[{\"buffer\":0,\"byteOffset\":1,\"byteLength\":3}]}";
            Files.writeString(file,json);
            var model=new ModelglTF(file.toString());check(model.bufferCount()==1 && model.buffer(0).get(3)==4,"glTF data");
            model.document().remove("buffers");check(model.document().has("buffers"),"metadata copy");
            Files.writeString(file,json.replace("\"byteLength\":3","\"byteLength\":5"));
            fails(IllegalArgumentException.class,()->new ModelglTF(file.toString()));
            Files.writeString(file,json.replace("data:application/octet-stream;base64,AQIDBA==","../escape.bin"));
            fails(IllegalArgumentException.class,()->new ModelglTF(file.toString()));
            byte[] glbJson="{\"asset\":{\"version\":\"2.0\"},\"buffers\":[{\"byteLength\":4}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int len=(glbJson.length+3)&~3;
            ByteBuffer glb=ByteBuffer.allocate(12+8+len+8+4).order(ByteOrder.LITTLE_ENDIAN);
            glb.putInt(0x46546C67).putInt(2).putInt(glb.capacity()).putInt(len).putInt(0x4E4F534A).put(glbJson);
            while(glb.position()<20+len)glb.put((byte)32);
            glb.putInt(4).putInt(0x004E4942).put(new byte[]{1,2,3,4});
            Path binary=dir.resolve("test.glb");Files.write(binary,glb.array());
            check(new ModelglTF(binary.toString()).buffer(0).get(2)==3,"GLB BIN");
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    static void rgba(){
        var img=new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB);img.setRGB(0,0,0x40102030);
        var pixels=JgpuJavax.rgba(img);
        check(pixels.remaining()==4 && pixels.get()==0x10 && pixels.get()==0x20 && pixels.get()==0x30 && pixels.get()==0x40,"RGBA channels");
    }
    public static void main(String[] args) throws Exception{
        allocator();deferred();host();models();rgba();
        System.out.println("PASS: aligned and concurrent allocator, deferred release, real host callbacks, glTF/GLB, RGBA");
    }
}
