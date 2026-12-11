#!/usr/bin/env python3
"""
Collects the macOS player programs RedTV ships into one folder that works on a Mac without Homebrew:

    <out>/libmpv.2.dylib   mpv's player library (loaded by the app through JNA)
    <out>/ffmpeg           joins YouTube's separate video and audio
    <out>/libs/*.dylib     every non-system library those two use, found by following their load commands

They come from Homebrew (`brew install mpv`, which brings ffmpeg). Each reference to a Homebrew library is rewritten
to @rpath/<name>, the two programs look in @loader_path/libs and the libraries next to themselves, and everything is
signed again ad hoc (rewriting breaks the signature, and Apple Silicon runs nothing unsigned).

Usage: python3 macos/bundle-tools.py <out folder>     (needs Homebrew with mpv installed, and Xcode's tools)
"""
import os
import shutil
import subprocess
import sys

SYSTEM = ("/usr/lib/", "/System/")


def run(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


def own_id(path):
    lines = run("otool", "-D", path).splitlines()
    return lines[1].strip() if len(lines) > 1 else None


def linked(path):
    """The install names this binary loads (not its own id)."""
    own = own_id(path)
    names = []
    for line in run("otool", "-L", path).splitlines()[1:]:
        if "(compatibility version" not in line:
            continue
        name = line.strip().split(" (compatibility version")[0].strip()
        if name != own:
            names.append(name)
    return names


def rpaths(path):
    out, lines = [], run("otool", "-l", path).splitlines()
    for i, line in enumerate(lines):
        if line.strip() == "cmd LC_RPATH":
            for follow in lines[i + 1:i + 4]:
                follow = follow.strip()
                if follow.startswith("path "):
                    out.append(follow[len("path "):].split(" (offset")[0])
    return out


def resolve(name, origin, brew):
    """Where the library [name], as referenced by the file at [origin], really is."""
    here = os.path.dirname(origin)
    if name.startswith("@loader_path/") or name.startswith("@executable_path/"):
        return os.path.realpath(os.path.join(here, name.split("/", 1)[1]))
    if name.startswith("@rpath/"):
        rest = name[len("@rpath/"):]
        searched = [p.replace("@loader_path", here).replace("@executable_path", here) for p in rpaths(origin)]
        searched += [os.path.join(brew, "lib")]
        for d in searched:
            candidate = os.path.join(d, rest)
            if os.path.isfile(candidate):
                return os.path.realpath(candidate)
        opt = os.path.join(brew, "opt")
        for formula in sorted(os.listdir(opt)):
            candidate = os.path.join(opt, formula, "lib", rest)
            if os.path.isfile(candidate):
                return os.path.realpath(candidate)
        raise SystemExit(f"can't find {name} (used by {origin})")
    return os.path.realpath(name)


def min_macos(path):
    """The oldest macOS this binary runs on (LC_BUILD_VERSION's minos, or LC_VERSION_MIN_MACOSX's version)."""
    lines = run("otool", "-l", path).splitlines()
    for i, line in enumerate(lines):
        if line.strip() in ("cmd LC_BUILD_VERSION", "cmd LC_VERSION_MIN_MACOSX"):
            for follow in lines[i + 1:i + 6]:
                parts = follow.split()
                if len(parts) == 2 and parts[0] in ("minos", "version"):
                    return tuple(int(x) for x in parts[1].split("."))
    return (0,)


def copy(src, dest, mode):
    shutil.copyfile(src, dest)
    os.chmod(dest, mode)


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    out = os.path.abspath(sys.argv[1])
    libs = os.path.join(out, "libs")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(libs)
    brew = run("brew", "--prefix").strip()
    roots = {
        os.path.join(out, "libmpv.2.dylib"): os.path.realpath(os.path.join(run("brew", "--prefix", "mpv").strip(), "lib", "libmpv.2.dylib")),
        os.path.join(out, "ffmpeg"): os.path.realpath(os.path.join(run("brew", "--prefix", "ffmpeg").strip(), "bin", "ffmpeg")),
    }
    copied = {}  # library file name -> where it came from
    edits = {}   # copied file -> install_name_tool arguments
    queue = []
    for dest, src in roots.items():
        copy(src, dest, 0o755)
        edits[dest] = []
        queue.append((dest, src))
    while queue:
        dest, src = queue.pop()
        for name in linked(dest):
            if name.startswith(SYSTEM):
                continue
            real = resolve(name, src, brew)
            base = os.path.basename(name)
            if base not in copied:
                copied[base] = real
                lib = os.path.join(libs, base)
                copy(real, lib, 0o644)
                edits[lib] = ["-id", "@rpath/" + base]
                queue.append((lib, real))
            elif copied[base] != real:
                print(f"warning: {base} is both {copied[base]} and {real}; using the first")
            edits[dest] += ["-change", name, "@rpath/" + base]
    for path, args in edits.items():
        for old in rpaths(path):
            args += ["-delete_rpath", old]
        args += ["-add_rpath", "@loader_path/libs" if os.path.dirname(path) == out else "@loader_path"]
        subprocess.run(["install_name_tool", *args, path], check=True, capture_output=True)
        subprocess.run(["codesign", "--force", "--sign", "-", path], check=True, capture_output=True)
    # Nothing may still point into Homebrew (the friend's Mac won't have it)
    bad = [f"{path}: {name}" for path in edits for name in linked(path) if not name.startswith(SYSTEM + ("@rpath/",))]
    if bad:
        raise SystemExit("still linked outside the bundle:\n" + "\n".join(bad))
    # The app can't run on an older macOS than its oldest-supporting library allows: the build reads this
    oldest = max(min_macos(p) for p in edits)
    minimum = ".".join(str(x) for x in (oldest + (0,))[:2])
    with open(os.path.join(out, "minimum-macos.txt"), "w") as f:
        f.write(minimum + "\n")
    print(f"needs macOS {minimum} or newer")
    size = sum(os.path.getsize(p) for p in edits) / 1e6
    print(f"{out}: libmpv.2.dylib, ffmpeg and {len(copied)} libraries, {size:.0f} MB")
    # Both start from this folder
    print(run(os.path.join(out, "ffmpeg"), "-hide_banner", "-version").splitlines()[0])
    import ctypes
    mpv = ctypes.CDLL(os.path.join(out, "libmpv.2.dylib"))
    mpv.mpv_client_api_version.restype = ctypes.c_ulong
    version = mpv.mpv_client_api_version()
    print(f"libmpv loads: client API {version >> 16}.{version & 0xffff}")


if __name__ == "__main__":
    main()
