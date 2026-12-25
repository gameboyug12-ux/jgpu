"""Internal Meson helpers for pinned Maven artifacts and isolated Java test JARs."""
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import urllib.request

MAVEN = "https://repo.maven.apache.org/maven2/"
LWJGL = "3.3.6"
GSON = "2.11.0"

# Pin every artifact to the exact Maven Central bytes for reproducible builds.
SHA256 = {
    "lwjgl-3.3.6.jar": "b00e2781b74cc829db9d39fb68746b25bb7b94ce61d46293457dbccddabd999c",
    "lwjgl-vulkan-3.3.6.jar": "07501098acdfe784f55f4f5ea2e99e33e89a1d18128ddbcd41571434b5e848e4",
    "gson-2.11.0.jar": "57928d6e5a6edeb2abd3770a8f95ba44dce45f3b23b7a9dc2b309c581552a78b",
    "lwjgl-3.3.6-natives-linux.jar": "2f0e65d6985d602c0e5e5aab6576db113a9a378a36f8144ec93b77a4fde5876c",
    "lwjgl-3.3.6-natives-linux-arm64.jar": "07643ee5e95635b710715b41900c2a05c3f08c74be9309ba0763e31431bfad3b",
    "lwjgl-3.3.6-natives-windows.jar": "a8d8edda34718bf70f68d14de1295b5bfc0f477a9607a3a9705d9e2d88538a8c",
    "lwjgl-3.3.6-natives-windows-arm64.jar": "17c8b4fc3ded615acf6097120cc31eefe9b93082878d8851f6903a6304ae5562",
    "lwjgl-3.3.6-natives-windows-x86.jar": "55ba30f2b07913ba59a8aefaa004b3c1e0aebe46655b91ef095f89ebc05bf37a",
}
NATIVES = {
    ("linux", "x86_64"): "natives-linux",
    ("linux", "aarch64"): "natives-linux-arm64",
    ("windows", "x86_64"): "natives-windows",
    ("windows", "aarch64"): "natives-windows-arm64",
    ("windows", "x86"): "natives-windows-x86",
}


def check_digest(path, expected):
    with path.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    if digest != expected:
        raise ValueError(f"SHA-256 mismatch: {path}; remove the invalid file and retry")


def resolve(cache_dir, offline_dir, system, cpu):
    native = NATIVES.get((system, cpu))
    if native is None:
        raise ValueError(f"Unsupported Java native platform: {system}/{cpu}")
    # Never modify the user's offline dependency directory.
    offline = bool(offline_dir)
    cache = Path(offline_dir or cache_dir).resolve()
    if offline and not Path(offline_dir).is_absolute():
        raise ValueError("maven_deps_dir must be an absolute path")
    if not offline:
        cache.mkdir(parents=True, exist_ok=True)
    artifacts = [
        ("org/lwjgl", "lwjgl", LWJGL, ""),
        ("org/lwjgl", "lwjgl-vulkan", LWJGL, ""),
        ("com/google/code/gson", "gson", GSON, ""),
        ("org/lwjgl", "lwjgl", LWJGL, f"-{native}"),
    ]
    for group, artifact, version, suffix in artifacts:
        name = f"{artifact}-{version}{suffix}.jar"
        output = cache / name
        if not output.is_file():
            if offline:
                raise FileNotFoundError(f"Missing offline artifact: {output}")
            url = f"{MAVEN}{group}/{artifact}/{version}/{name}"
            request = urllib.request.Request(url, headers={"User-Agent": "JGPU-Meson/0.1"})
            with tempfile.NamedTemporaryFile(dir=cache, suffix=".part", delete=False) as temp:
                temporary = Path(temp.name)
            try:
                with urllib.request.urlopen(request, timeout=90) as response:
                    with temporary.open("wb") as dest:
                        while chunk := response.read(1024 * 1024):
                            dest.write(chunk)
                check_digest(temporary, SHA256[name])
                temporary.replace(output)
            finally:
                temporary.unlink(missing_ok=True)
        check_digest(output, SHA256[name])
        # One path per line; Meson builds compile and runtime classpaths.
        print(output)


def compile_tests(javac, jar, out, classpath, *sources):
    output = Path(out).resolve()
    # Isolated temporary directory avoids stale .class files from deleted sources.
    with tempfile.TemporaryDirectory(prefix="jgpu-tests-", dir=output.parent) as temporary:
        classes = Path(temporary) / "classes"
        classes.mkdir()
        subprocess.run(
            [javac, "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
             "-d", str(classes), *sources],
            check=True,
        )
        packaged = Path(temporary) / "tests.jar"
        subprocess.run(
            [jar, "--create", "--file", str(packaged), "-C", str(classes), "."],
            check=True,
        )
        packaged.replace(output)


def main():
    command, *args = sys.argv[1:]
    if command == "resolve":
        resolve(*args)
    elif command == "compile-tests":
        compile_tests(*args)
    else:
        raise ValueError(f"Unknown helper command: {command}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"JGPU Meson: {exc}")
