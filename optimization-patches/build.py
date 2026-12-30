"""Build and verify a local Purpur 1171 runtime JAR using Python 3.10+ and JDK 17."""
import argparse
import copy
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
NMS = "net/minecraft/server/v1_16_R3/"
HELPERS = "hw/purpur/patch/"
NBT = "it/unimi/dsi/fastutil/objects/HwNbtEntries.class"
TRACKING = HELPERS + "TrackingPassengers.class"
TRACKER = NMS + "PlayerChunkMap$EntityTracker.class"
ENTITY = NMS + "Entity.class"
DROP = NMS + "EntityItem.class"
TAG = NMS + "NBTTagCompound.class"
HEX_COLOR = NMS + "ChatHexColor.class"

# File-content fingerprints include every class and resource. ZIP timestamps and
# compression are irrelevant. Both legacy variants already have the original hooks.
INPUTS = {
    "b491f819fc85582d34bf8ce278a7fa210291fc3874edff38c83405adf42e8d22": "stock",
    "aa4a4a2ca105c91dfb3d1389adc274a4f4eb01e24583fed243e08530d13387ea": "legacy",
    "364344b720ccc35e55fb8b299bdb4279c97056c60a71e7898111439129105ba0": "legacy",
}
HOOKS = {
    ENTITY: "059e9751e6bedc681d6f395337d09243da6c17c48efcd434630affd831e788e4",
    TRACKER: "01d97b67abc6e022b2734c673d5f9abdb8dfff16b832905fc722e34927057e29",
    TAG: "21ca2349f5c6ac3d659a7c7c921979d3bbbfc17413b17f584580c123c7ace317",
    TRACKING: "b38d873eceeb5c3c9f134642a4f0435c071d8bab8208be273a32929cbe276b7a",
    HELPERS + "TrackingPassengers$1.class": "f1a49161f0b95d7442dd55eef5dec53bcaa6fa446207402f127bdc8a5b33132a",
    HELPERS + "NbtCompoundMapComparison.class": "87ff74b6e44218b0d9d1c9dfbb4e05f3a6099ec38de480bd2839d4660b54e0b1",
}
RULES = {NMS + "CriterionTrigger" + suffix + ".class"
         for suffix in ("Abstract", "InventoryChanged", "InventoryChanged$a")}
ADDITIONS = {NMS + "HwHotOps.class"}
ADDITIONS.update(NMS + "HwInventorySet" + s + ".class" for s in ("", "$1", "$Index", "$Matches", "$Scan"))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def identify(jar):
    entries = jar.infolist()
    require(len(entries) <= 40000 and sum(e.file_size for e in entries) <= 160_000_000, "Unexpected archive size")
    require(entries and entries[0].header_offset == 0, "Expected a plain runtime JAR")
    require(all(x.header_offset < y.header_offset for x, y in zip(entries, entries[1:])), "Unordered ZIP records")
    seen = set()
    digest = hashlib.sha256()
    for entry in sorted(entries, key=lambda e: e.filename):
        name = entry.filename
        require(name == entry.orig_filename and not entry.flag_bits & 1, "Invalid or encrypted ZIP record")
        require("\\" not in name and ":" not in name and
                not {"", ".", ".."}.intersection(name.removesuffix("/").split("/")), "Invalid entry name")
        require(name not in seen or name == "META-INF/maven/", "Duplicate file " + name)
        seen.add(name)
        if entry.is_dir():
            require(entry.file_size == 0, "Non-empty directory record")
            continue
        require(not name.upper().endswith((".SF", ".RSA", ".DSA", ".EC")), "Signed JAR")
        digest.update(name.encode("utf-8") + b"\0")
        digest.update(hashlib.sha256(jar.read(entry)).digest())
    kind = INPUTS.get(digest.hexdigest())
    require(kind is not None, "Unsupported input. Supply the unmodified Purpur 1171 runtime JAR.")
    return kind


def files(root):
    return {p.relative_to(root).as_posix(): p.read_bytes() for p in root.rglob("*.class")}


def save(root, name, data):
    dest = root / name
    dest.parent.mkdir(parents=True, exist_ok=True)
    with dest.open("xb") as stream:
        stream.write(data)


def classpath(*paths):
    return os.pathsep.join(map(str, paths))


def run(directory, *cmd):
    result = subprocess.run([str(s) for s in cmd], cwd=directory, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, timeout=240)
    output = result.stdout.decode("utf-8", errors="replace")
    if result.returncode:
        raise RuntimeError(f"{Path(cmd[0]).name} failed\n{output}")
    return output


def compile_java(jdk, work, dest, cp, sources, *, release=17, debug=True):
    dest.mkdir(parents=True, exist_ok=True)
    flags = [] if debug else ["-g:none"]
    run(work, jdk / "bin/javac", "--release", release, "-proc:none", "-encoding", "UTF-8",
        "-J-XX:ActiveProcessorCount=2", *flags, "-d", dest, "-cp", cp, *sources)


def build_classes(work, core, kind, jdk, compiler, *, hex_colors=False):
    tools = work / "tools"
    hooks = work / "hooks"
    output = work / "output"
    sources = sorted((ROOT / "tools").glob("*.java"))
    if hex_colors:
        sources.append(ROOT / "tools/hex/PatchHex.java")
    compile_java(jdk, work, tools, core, sources)
    compile_java(compiler, work, output, core, [ROOT / "src/HwNbtEntries.java"], debug=False)
    compile_java(compiler, work, output, core, [ROOT / "src/HwInventorySet.java", ROOT / "src/HwHotOps.java"])

    def patch(tool, *args):
        run(work, jdk / "bin/java", "-Xmx384m", "-XX:ActiveProcessorCount=2",
            "-cp", classpath(tools, core), tool, *args)

    with zipfile.ZipFile(core) as jar:
        if kind == "stock":
            original = work / "original"
            for name in (ENTITY, TRACKER, TAG):
                save(original, Path(name).name, jar.read(name))
            (hooks / NMS).mkdir(parents=True)
            patch("InstallHooks", original, hooks / NMS)
            compile_java(jdk, work, hooks, classpath(output, core),
                         [ROOT / "src/NbtCompoundMapComparison.java", ROOT / "src/TrackingPassengers.java"],
                         release=8, debug=False)
        else:
            for name in HOOKS:
                save(hooks, name, jar.read(name))
        require({name: sha(data) for name, data in files(hooks).items()} == HOOKS, "Hook layout changed")
        save(hooks, DROP, jar.read(DROP))

    patch("PatchEntities", hooks, output)
    patch("PatchInventory", core, output)
    if hex_colors:
        patch("PatchHex", core, output)
    changes = files(output)
    replaced, added = RULES | {ENTITY, DROP}, ADDITIONS.copy()
    if hex_colors:
        replaced.add(HEX_COLOR)
    require(set(changes) == replaced | added | {TRACKING, NBT}, "Unexpected class output")
    if kind == "stock":
        # Entity and TrackingPassengers have already received the second transformation.
        for name in set(HOOKS) - {ENTITY, TRACKING}:
            changes[name] = (hooks / name).read_bytes()
        replaced.update({TRACKER, TAG})
        added.update({TRACKING, HELPERS + "TrackingPassengers$1.class",
                      HELPERS + "NbtCompoundMapComparison.class", NBT})
    else:
        replaced.update({TRACKING, NBT})
    require(set(changes) == replaced | added and replaced.isdisjoint(added), "Invalid patch plan")
    return changes, replaced, added


def assemble(core, destination, changes, replaced, added):
    # Preserve the compressed bytes and metadata of unrelated entries, including
    # the duplicate META-INF/maven/ directory in the official 1171 runtime.
    raw = core.read_bytes()
    with zipfile.ZipFile(core) as src, zipfile.ZipFile(destination, "x") as out:
        names = set(src.namelist())
        require(replaced <= names and not added & names, "Unexpected class collision")
        entries = src.infolist()
        ends = [i.header_offset for i in entries[1:]] + [src.start_dir]
        for info, end in zip(entries, ends):
            name = info.filename
            record = copy.copy(info)
            if name in replaced:
                out.writestr(record, changes[name])
                continue
            record.header_offset = out.fp.tell()
            out.fp.write(raw[info.header_offset:end])
            out.start_dir = out.fp.tell()
            out.filelist.append(record)
            out.NameToInfo[name] = record
        for name in sorted(added):
            info = zipfile.ZipInfo(name, (2026, 12, 28, 12, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            out.writestr(info, changes[name])
        out.comment = src.comment
    with zipfile.ZipFile(core) as src, zipfile.ZipFile(destination) as out:
        require(src.namelist() + sorted(added) == out.namelist(), "Unexpected output entries")
        for original, result in zip(src.infolist(), out.infolist()):
            name = result.filename
            before, after = src.read(original), out.read(result)
            require((before != after) == (name in replaced), "Unexpected difference in " + name)
            if name in replaced:
                require(after == changes[name], "Mismatched replacement " + name)
        for name in added:
            require(out.read(name) == changes[name], "Mismatched addition " + name)
    print(f"Verified {len(replaced)} changed and {len(added)} new class files", flush=True)


def verify(work, jdk, jar, *, hex_baseline=None):
    tests = work / "tests"
    sources = sorted((ROOT / "test").glob("*.java"))
    if hex_baseline is not None:
        sources.extend([ROOT / "test/hex/HexCheck.java", ROOT / "test/hex/HexWire.java"])
    compile_java(jdk, work, tests, jar, sources)
    package = "net.minecraft.server.v1_16_R3."
    cases = (
        ("VerifyHooks", "HOOKS PASS sites=11", [jar]),
        ("VerifyNbt", "VERIFY_NBT PASS checks=2106703", []),
        ("ExtraCases", "EXTRA_NBT PASS callbacks=168392", []),
        (package + "CheckInventory", "INVENTORY PASS checks=514530 orderedComparisons=4591", [jar]),
        (package + "InventoryCallbacks", "INVENTORY_CALLBACKS PASS cases=6", []),
        (package + "HotCheck", "HOT PASS checks=45028 trace=dda6a7df7ce024f5", []),
        (package + "CtorProbe", "CTOR PASS checks=2954 registry=976 types=79 unusual=[] customHashCalls=1", []),
    )

    def check(runtime, name, marker, args):
        out = run(work, jdk / "bin/java", "-Xmx680m", "-XX:ActiveProcessorCount=2", "-Xverify:all",
                  "-cp", classpath(tests, runtime), name, *args)
        require(marker in out, f"Unexpected {name} result\n{out}")
        print(next(line for line in out.splitlines() if marker in line), flush=True)

    for case in cases:
        check(jar, *case)
    if hex_baseline is not None:
        reference = work / "hex-reference.bin"
        for label, runtime in (("base", hex_baseline), ("hex", jar)):
            count = 0 if label == "base" else 1 << 24
            check(runtime, "HexCheck", f"HEX CHECK PASS {label} rgb={count} ", [label])
            check(runtime, "HexWire", f"HEX WIRE PASS {label} packets=128 concurrent=512 ", [label, reference])


def build(source, destination, jdk, compiler, *, hex_colors=False):
    require(source.is_file() and source.stat().st_size <= 160_000_000, "Expected a 1171 runtime file")
    require(not destination.exists() and not destination.is_symlink(), "Output must be a new file")
    require(destination.suffix.lower() == ".jar", "Choose a .jar output")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="purpur-1171-", dir=destination.parent) as temp:
        work = Path(temp).resolve()
        core, candidate = work / "input.jar", work / "candidate.jar"
        shutil.copyfile(source, core)
        with zipfile.ZipFile(core) as jar:
            kind = identify(jar)
        print(f"Recognized {kind} 1171 runtime", flush=True)
        version = run(work, jdk / "bin/javac", "-version")
        require(any(line.startswith("javac 17.") for line in version.splitlines()), "Use JDK 17 for the build tools")
        changes, replaced, added = build_classes(work, core, kind, jdk, compiler, hex_colors=hex_colors)
        assemble(core, candidate, changes, replaced, added)
        verify(work, jdk, candidate, hex_baseline=core if hex_colors else None)
        print("SHA-256", sha(candidate.read_bytes()), flush=True)
        # Hard linking within one filesystem provides atomic creation with no overwrite.
        os.link(candidate, destination)
    print("Created", destination)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="Local 1171 runtime JAR")
    parser.add_argument("--output", type=Path, required=True, help="New JAR path")
    parser.add_argument("--jdk", type=Path, required=True, help="JDK 17 installation directory")
    parser.add_argument("--compiler", type=Path, help="Optional JDK for the new helpers, targeting Java 17")
    parser.add_argument("--hex-colors", action="store_true",
                        help="Also optimize RGB chat color formatting and compare serialized packets")
    options = parser.parse_args()
    try:
        build(options.input.resolve(), options.output.absolute(), options.jdk.resolve(),
              (options.compiler or options.jdk).resolve(), hex_colors=options.hex_colors)
    except (OSError, ValueError, RuntimeError, subprocess.TimeoutExpired, zipfile.BadZipFile) as error:
        parser.exit(1, f"Build failed: {error}\n")
