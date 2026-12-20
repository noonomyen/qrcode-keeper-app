#!/usr/bin/env python3
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

DEFAULT_ABIS = ["arm64-v8a", "x86_64"]
REQUIRED_ABI_FILES = [
    "include/ncnn/net.h",
    "lib/libncnn.a",
    "lib/libglslang.a",
    "lib/libglslang-default-resource-limits.a",
    "lib/libMachineIndependent.a",
    "lib/libOSDependent.a",
    "lib/libGenericCodeGen.a",
    "lib/libSPIRV.a",
    "lib/cmake/ncnn/ncnnConfig.cmake",
]


def tool_name(name):
    return name + ".exe" if os.name == "nt" else name


def abi_ready(root):
    return all((root / relative).is_file() for relative in REQUIRED_ABI_FILES)


SUBMODULE_MARKERS = [
    ("third_party/ncnn", "CMakeLists.txt"),
    ("third_party/ncnn/glslang", "CMakeLists.txt"),
    ("third_party/PaddleOCR-ncnn-CPP", "CMakeLists.txt"),
    ("third_party/pp-OCRv5-6-ncnn", "README.md"),
]


def ensure_submodule_sources():
    root = Path(__file__).resolve().parent.parent
    if not all((root / relative / marker).is_file() for relative, marker in SUBMODULE_MARKERS):
        try:
            subprocess.run(
                ["git", "-C", str(root), "submodule", "update", "--init", "--recursive"],
                check=True,
                timeout=600,
            )
        except FileNotFoundError:
            raise RuntimeError("git not found; initialize repository submodules manually")
        except subprocess.CalledProcessError as error:
            raise RuntimeError(f"cannot initialize repository submodules: {error}")
    if not all((root / relative / marker).is_file() for relative, marker in SUBMODULE_MARKERS):
        raise RuntimeError("required repository submodules are incomplete")
    return root / "third_party" / "ncnn"


def abi_options(abi):
    common = [
        "-DNCNN_VULKAN=ON",
        "-DNCNN_SIMPLEVK=ON",
        "-DNCNN_OPENMP=OFF",
        "-DNCNN_SIMPLEOMP=OFF",
        "-DNCNN_SYSTEM_GLSLANG=OFF",
        "-DNCNN_RUNTIME_CPU=OFF",
        "-DNCNN_SHARED_LIB=OFF",
        "-DNCNN_BUILD_TOOLS=OFF",
        "-DNCNN_BUILD_EXAMPLES=OFF",
        "-DNCNN_BUILD_BENCHMARK=OFF",
        "-DNCNN_BUILD_TESTS=OFF",
        "-DNCNN_INSTALL_SDK=ON",
        "-DNCNN_PIXEL=ON",
        "-DNCNN_PIXEL_ROTATE=OFF",
        "-DNCNN_PIXEL_AFFINE=OFF",
        "-DNCNN_PIXEL_DRAWING=OFF",
    ]
    if abi == "arm64-v8a":
        common += [
            "-DNCNN_VFPV4=OFF",
            "-DNCNN_ARM82=OFF",
            "-DNCNN_ARM82DOT=OFF",
            "-DNCNN_ARM82FP16FML=OFF",
            "-DNCNN_ARM84BF16=OFF",
            "-DNCNN_ARM84I8MM=OFF",
            "-DNCNN_ARM86SVE=OFF",
            "-DNCNN_ARM86SVE2=OFF",
            "-DNCNN_ARM86SVEBF16=OFF",
            "-DNCNN_ARM86SVEI8MM=OFF",
            "-DNCNN_ARM86SVEF32MM=OFF",
        ]
    elif abi == "x86_64":
        common += [
            "-DNCNN_AVX=OFF",
            "-DNCNN_AVX2=OFF",
            "-DNCNN_FMA=OFF",
            "-DNCNN_FMA4=OFF",
            "-DNCNN_F16C=OFF",
            "-DNCNN_XOP=OFF",
            "-DNCNN_AVXVNNI=OFF",
            "-DNCNN_AVXVNNIINT8=OFF",
            "-DNCNN_AVXVNNIINT16=OFF",
            "-DNCNN_AVXNECONVERT=OFF",
            "-DNCNN_AVX512=OFF",
            "-DNCNN_AVX512VNNI=OFF",
            "-DNCNN_AVX512BF16=OFF",
            "-DNCNN_AVX512FP16=OFF",
        ]
    return common


def build_abi(cache, source, ndk, cmake, abi):
    install_root = cache / "toolchain"
    target = install_root / abi
    if abi_ready(target):
        print(f"ncnn {abi} already present, skipping")
        return
    temp_target = install_root / (abi + ".tmp")
    if temp_target.exists():
        shutil.rmtree(temp_target)
    build = cache / "build" / abi
    if build.exists():
        shutil.rmtree(build)
    build.mkdir(parents=True)
    ninja = cmake.parent / tool_name("ninja")
    if not ninja.is_file():
        raise RuntimeError(f"Ninja not found: {ninja}")
    command = [
        str(cmake),
        "-G",
        "Ninja",
        f"-DCMAKE_MAKE_PROGRAM={ninja}",
        f"-DCMAKE_TOOLCHAIN_FILE={ndk}/build/cmake/android.toolchain.cmake",
        f"-DANDROID_ABI={abi}",
        "-DANDROID_PLATFORM=android-26",
        "-DANDROID_STL=c++_static",
        "-DCMAKE_BUILD_TYPE=Release",
        '-DCMAKE_C_FLAGS_RELEASE=-Os -DNDEBUG',
        '-DCMAKE_CXX_FLAGS_RELEASE=-Os -DNDEBUG',
        f"-DCMAKE_INSTALL_PREFIX={temp_target}",
        *abi_options(abi),
        str(source),
    ]
    print(f"configuring ncnn {abi}")
    try:
        subprocess.run(command, check=True, cwd=build, timeout=600)
        print(f"building ncnn {abi}")
        subprocess.run(
            [
                str(cmake),
                "--build",
                str(build),
                "--target",
                "install",
                "--parallel",
                str(os.cpu_count() or 4),
            ],
            check=True,
            timeout=1800,
        )
        if not abi_ready(temp_target):
            raise RuntimeError(f"ncnn install incomplete for {abi}")
        if target.exists():
            shutil.rmtree(target)
        os.replace(temp_target, target)
    except Exception:
        if temp_target.exists():
            shutil.rmtree(temp_target)
        raise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True)
    parser.add_argument("--cache-root", required=True)
    parser.add_argument("--sdk", required=True)
    parser.add_argument("--ndk-version", required=True)
    parser.add_argument("--cmake-version", required=True)
    parser.add_argument("--abis", nargs="+", default=DEFAULT_ABIS)
    args = parser.parse_args()

    source = ensure_submodule_sources()
    cache = Path(args.cache_root) / args.version
    toolchain = cache / "toolchain"
    if all(abi_ready(toolchain / abi) for abi in args.abis):
        print(f"ncnn {args.version} already present, skipping")
        return 0
    sdk = Path(args.sdk)
    ndk = sdk / "ndk" / args.ndk_version
    cmake = sdk / "cmake" / args.cmake_version / "bin" / tool_name("cmake")
    if not ndk.is_dir():
        raise RuntimeError(f"Android NDK not found: {ndk}")
    if not cmake.is_file():
        raise RuntimeError(f"CMake not found: {cmake}")
    for abi in args.abis:
        build_abi(cache, source, ndk, cmake, abi)
    build_cache = cache / "build"
    if build_cache.exists():
        shutil.rmtree(build_cache)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as error:
        print(f"prepare_ncnn failed: {error}", file=sys.stderr)
        sys.exit(1)
