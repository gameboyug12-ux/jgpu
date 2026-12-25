project(
  'jgpu', 'java',
  version: '0.1.0',
  license: 'MIT',
  license_files: 'LICENSE',
  meson_version: '>=1.3.0',
  default_options: ['warning_level=0'],
)

if meson.is_cross_build()
  error('JGPU Meson currently supports native Java builds only.')
endif
if not meson.get_compiler('java').version().version_compare('>=17')
  error('JGPU requires JDK 17 or newer.')
endif

python = import('python').find_installation()
if not python.language_version().version_compare('>=3.11')
  error('JGPU dependency resolution requires Python 3.11 or newer.')
endif
java = find_program('java', required: true)
javac = find_program('javac', required: true)
jar_tool = find_program('jar', required: true)
helper = files('tools/meson_java.py')
classpath_sep = host_machine.system() == 'windows' ? ';' : ':'

# Resolve the matching platform native JAR at setup time. Cached downloads
# are checked against pinned SHA-256 digests; offline mode uses an existing directory.
deps = run_command(
  python, helper, 'resolve',
  meson.current_build_dir() / 'java-deps', get_option('maven_deps_dir'),
  host_machine.system(), host_machine.cpu_family(),
  check: true,
).stdout().strip().split('\n')
compile_jars = [deps[0], deps[1], deps[2]]
compile_cp = classpath_sep.join(compile_jars)
runtime_cp = classpath_sep.join(deps)

sources = files(
  'org/jgpu/JGPU.java',
  'org/jgpu/JGPUCtx.java',
  'org/jgpu/JGPUEnums.java',
  'org/jgpu/JGPULogicalDevice.java',
  'org/jgpu/JGPUPhyisicalDevice.java',
  'org/jgpu/JGPUShader.java',
  'org/jgpu/JGPUTexture.java',
  'org/jgpu/backends/vk/VK14Backend.java',
  'org/jgpu/backends/vk/allocator/vk14/BlockAllocator.java',
  'org/jgpu/backends/vk/allocator/vk14/CmdBuffer.java',
  'org/jgpu/backends/vk/allocator/vk14/DeferredFreeQueue.java',
  'org/jgpu/backends/vk/allocator/vk14/HostAllocator.java',
  'org/jgpu/backends/vk/allocator/vk14/VulkanBufferAllocator.java',
  'org/jgpu/backends/vk/impl/vk14/VK14ComputePipeline.java',
  'org/jgpu/backends/vk/impl/vk14/VK14CtxJGPU.java',
  'org/jgpu/backends/vk/impl/vk14/VK14JGPU.java',
  'org/jgpu/backends/vk/impl/vk14/VK14LogicalDevice.java',
  'org/jgpu/backends/vk/impl/vk14/VK14PhisicalDevice.java',
  'org/jgpu/backends/vk/impl/vk14/VK14Shader.java',
  'org/jgpu/backends/vk/impl/vk14/VK14Texture.java',
  'org/jgpu/extentions/JGPUProfile.java',
  'org/jgpu/extentions/impl/vk/VKExtentions.java',
  'org/jgpu/extentions/javax/JgpuJavax.java',
  'org/jgpu/model/ModelglTF.java',
)

# Native Meson Java target. The produced JAR is a thin library, not a fat JAR.
jgpu = jar(
  'jgpu-' + meson.project_version(),
  sources,
  java_args: ['--release', '17', '-encoding', 'UTF-8', '-cp', compile_cp],
  java_resources: structured_sources('LICENSE'),
  install: true,
)
custom_target(
  'jgpu-sources',
  input: [sources, files('LICENSE')],
  output: 'jgpu-' + meson.project_version() + '-sources.jar',
  command: [jar_tool, '--create', '--file', '@OUTPUT@', '-C', meson.project_source_root(), 'org', '-C', meson.project_source_root(), 'LICENSE'],
  build_by_default: true,
)

# Compile tests against the real library JAR without putting tests in the
# shipped artifact. Meson owns the dependency graph and schedules this target.
test_sources = files(
  'tests/org/jgpu/tests/UnitChecks.java',
  'tests/org/jgpu/tests/VulkanSmoke.java',
)
test_cp = jgpu.full_path() + classpath_sep + compile_cp
tests_jar = custom_target(
  'jgpu-tests',
  input: test_sources,
  output: 'jgpu-tests.jar',
  command: [python, helper, 'compile-tests', javac, jar_tool, '@OUTPUT@', test_cp, '@INPUT@'],
  depends: jgpu,
  depend_files: compile_jars,
  build_by_default: true,
)
test_runtime_cp = classpath_sep.join([tests_jar.full_path(), jgpu.full_path(), runtime_cp])

test(
  'unitCheck', java,
  args: ['-cp', test_runtime_cp, 'org.jgpu.tests.UnitChecks'],
  depends: [jgpu, tests_jar],
  timeout: 120,
)
smoke_args = [
  '-cp', test_runtime_cp, 'org.jgpu.tests.VulkanSmoke', get_option('vulkan_version'),
]
run_target('vulkanSmoke', command: [java, smoke_args], depends: [jgpu, tests_jar])
if get_option('vulkan_smoke')
  test('vulkanSmoke', java, args: smoke_args, depends: [jgpu, tests_jar], timeout: 120)
endif

summary({
  'Java release': '17',
  'Dependency directory': get_option('maven_deps_dir') == '' ? 'build-local Maven cache' : get_option('maven_deps_dir'),
  'Vulkan smoke in meson test': get_option('vulkan_smoke'),
  'Vulkan smoke API': get_option('vulkan_version'),
})
