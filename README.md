# JGPU

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Java GPU library built on LWJGL and Vulkan. The initial working foundation (0.1.0)
keeps the original root `org/` package layout.

## Build and test

Requirements: JDK 17+, Windows or Linux (64-bit x86 / ARM64). Choose Meson or Gradle.
Vulkan device operations require a compatible driver and Vulkan loader.
Dependencies are resolved from Maven Central, not bundled in Git.

### Meson (standalone, no Gradle required)

Install Python 3.11+, Meson 1.3+ and Ninja. Ensure the JDK's `java`, `javac`
and `jar` commands are on PATH (use a JDK matching the native CPU architecture).

```powershell
python -m pip install meson ninja
meson setup build-meson
meson compile -C build-meson
meson test -C build-meson --print-errorlogs
```

Meson uses its native Java `jar()` target and builds Java 17-compatible bytecode.
The files are `build-meson/jgpu-0.1.0.jar` and
`build-meson/jgpu-0.1.0-sources.jar`. A separate test JAR is not shipped in
the library. Maven dependencies are fetched automatically during setup,
cached in `build-meson/java-deps/` and verified using pinned SHA-256 hashes.
No PowerShell wrapper or Gradle installation is needed.

To build without network access, supply an absolute path containing the
matching original LWJGL 3.3.6 core, Vulkan and platform native JARs, and
Gson 2.11.0. Meson verifies but does not modify that directory:

```powershell
meson setup build-meson -Dmaven_deps_dir=C:/jgpu/deps
meson compile -C build-meson
```

Optional GPU tests (requires a working Vulkan driver):

```powershell
meson compile -C build-meson vulkanSmoke
meson configure build-meson -Dvulkan_smoke=true -Dvulkan_version=14
meson test -C build-meson --print-errorlogs
```

The default smoke test uses Vulkan 1.2; set `-Dvulkan_version=14` to request 1.4.
Add new Java sources to the `sources` list in the root `meson.build`.
The Meson build supports native Windows and Linux, not cross-compilation.

### Gradle (alternative)

With Gradle 8.x:

```powershell
gradle build
gradle vulkanSmoke
```

The JAR is generated at `build/libs/jgpu-0.1.0.jar`, with a separate sources JAR.
The library JAR is not a fat JAR; consumers need LWJGL core, Vulkan, the
platform-specific LWJGL native JAR, and Gson. `gradle check` runs the CPU/native
callback checks; `vulkanSmoke` additionally requires a Vulkan 1.2+ driver, and
exercises real Vulkan resources. To directly exercise the 1.4 path, pass version
14 to the `org.jgpu.tests.VulkanSmoke` main class.

## Quick start

```java
import org.jgpu.backends.vk.impl.vk14.VK14JGPU;
import org.jgpu.backends.vk.allocator.vk14.VulkanBufferAllocator;
import static org.lwjgl.vulkan.VK10.*;

try (var gpu = new VK14JGPU();
     var ctx = gpu.initvk(14);
     var physical = ctx.initdevice();
     var device = physical.createLogicalDevice();
     var buffer = device.allocator().createBuffer(
         4096, VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
         VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) {
    buffer.map().putInt(123);
    buffer.flush();
    System.out.println(device.allocator().statistics());
}
```

Use `initvk(12)` for a Vulkan 1.2 driver, `14` for 1.4, or an encoded
Vulkan API version from 1.2–1.4. The backend intentionally does not silently
downgrade a requested version. The default device selection prefers discrete GPUs
with a combined graphics/compute queue.

## Implemented

- Vulkan instance, physical-device selection, logical device and queue lifecycle.
- 4 MiB per-memory-type pooled allocator with aligned ranges, coalescing,
  separate dedicated and non-coherent host allocations, statistics and trimming.
- Host-allocation callbacks with native aligned allocations, reallocations and
  leak detection; standalone helper for callers needing custom Vulkan callbacks.
- Buffer mapping, coherent/non-coherent cache management, native image allocation,
  completion-value deferred releases and synchronized command submission.
- SPIR-V shader module creation; descriptor-free compute pipeline and dispatch.
- RGBA8 image upload, Vulkan image view and sampler; Java ImageIO bridge.
- glTF 2.0 and GLB binary buffer loading, buffer-view validation and GPU upload.
- Device extension discovery and capability reporting.

## Resource safety

Use try-with-resources; close dependent resources before their parent device.
The allocator serializes allocation, release, mapping and cache operations.
Host accesses to mapped memory and raw Vulkan handles remain the caller's
responsibility. Never destroy a resource referenced by pending GPU work. Use a
single ordered completion domain for `retire`/`collect` and provide only
observed completion values. A device must remain alive while its allocator or
resources are used. `submitImmediate` is blocking and records under a queue/pool
lock; the recording callback must not recursively submit or destroy resources.
Cached empty blocks can be discarded with `trim()`.

`VK14Shader.createFromSpirV(ByteBuffer)` expects little-endian SPIR-V
bytecode; the legacy LongBuffer overload packs two words per long.
Direct SPIR-V module selection via `BindShader` is not GPU pipeline binding.
For WGSL, install a WGSL-to-SPIR-V compiler using `setWgslCompiler`;
JGPU does not ship a WGSL compiler. The compute helper does not create
descriptors or push constants. glTF uploads raw buffers, not a full scene graph,
materials, animations or rendering.

## Scope / pending features

This is a headless Vulkan foundation, not yet a complete 2D/3D renderer.
Window surfaces, swapchains, graphics pipelines, descriptors, render passes,
advanced synchronization and optional feature enabling remain to be built.
DX11/DX12 and Android backends are not implemented. The default API does not
enable optional Vulkan features or extensions. Use the underlying LWJGL handles
for additional Vulkan functionality and manage external synchronization yourself.

## License

JGPU is licensed under the [MIT License](LICENSE). Copyright (c) 2026 gameboyug12-ux.
The project license applies to JGPU's own code; separately resolved dependencies
(including LWJGL and Gson) retain their respective licenses.
