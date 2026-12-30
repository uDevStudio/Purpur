# Runtime optimizations for Purpur 1.16.5 build 1171

This optional module builds a new local server JAR from an existing Purpur runtime. It includes Java source for the helpers, narrow bytecode transformations and offline regression tests. The original Gradle build and Paper patch series remain independent.

## Build and test

Use the expanded server JAR produced by the official build 1171 launcher, typically named **cache/patched_1.16.5.jar**. The official runtime has SHA-256 **74c2e04547b1a2e776d60dd7f452094c0b0a7e8b59ca3a054a8cb32465794e60**. The smaller Paperclip launcher cannot be used as input.

Use CPython 3.10 or later, a full JDK 17 and a local output directory that supports hard links. Run this command from the repository root with your own paths.

~~~sh
python3 optimization-patches/build.py \
  --input /path/to/cache/patched_1.16.5.jar \
  --output /path/to/build/purpur-1171-optimized.jar \
  --jdk /path/to/jdk-17
~~~

On Windows, run the command on one line with the paths quoted.

~~~powershell
python .\optimization-patches\build.py --input ".\cache\patched_1.16.5.jar" --output ".\build\purpur-1171-optimized.jar" --jdk "$env:JAVA_HOME"
~~~

To include the optional RGB chat color formatter, append **--hex-colors** to either command. Use the same input runtime and a new output path when comparing both builds. Omitting the flag keeps the original formatter and skips the two additional color tests.

The driver uses the ASM classes already present in the input. It runs each test in a fresh JVM with bytecode verification enabled. A failed build leaves the original file alone. The driver creates a new output only after all checks pass and refuses to replace an existing file. Run the resulting server directly with Java 17 or a compatible newer JVM. Keep the original file for rollback. The original launcher's cache management may replace a modified cache entry.

The default build uses JDK 17 throughout. An optional **--compiler /path/to/jdk-25** selects a different javac for the three new helpers, always with **--release 17**. The hook installer, older helper compilation and tests continue to use JDK 17. Compilers can produce different class files for the same source. The build was checked with Corretto 17.0.21.1 alone and with JBR 25.0.5.1 as the optional compiler.

## Compatibility and scope

The driver fingerprints the names and decompressed contents of every input file before compiling or running anything from the JAR. It recognizes the stock runtime and two earlier 1171 variants containing the original passenger and NBT hooks. Other builds, repeated application, signed archives and duplicate files are rejected. The official duplicate directory marker under META-INF/maven is preserved. The ZIP writer copies untouched records and checks every output entry.

* On stock 1171 the module replaces seven classes and adds ten. It installs the passenger, existing-viewer and NBT hooks required by the optimizations.
* On an accepted earlier variant it replaces seven classes and adds six. It verifies the hooks already present. Unrelated existing modifications remain as supplied.
* With **--hex-colors** the driver replaces one additional class, ChatHexColor, on all three supported inputs. The option works with either compiler selection.
* The module targets the v1_16_R3 names, call sites and bundled fastutil layout of these specific builds. A future upgrade requires reviewing the transformations and tests before accepting a new input.
* Output is an expanded server runtime. Paperclip, upstream sources, dependencies and generated class files are excluded from this source module. No downloads, running server, user data or network access are required during the build.

## Behavior

**NBT compound comparisons.** For exact Object2ObjectOpenHashMap instances, the helper inspects the active arrays on each call. Small matching table layouts can skip redundant lookups. Other layouts use an ordered scan with explicit null-key and default-value handling. Map subclasses keep their original equality implementation. The helper holds no references or comparison results across calls.

**Inventory advancement criteria.** A stable listener set of 96 to 8,192 entries can build an index after three full scans. Single concrete items from eligible JSON rules are indexed by item identity. General rules remain candidates. The iterator merges both groups in the original set order. Mutations invalidate the index. Public constructor arguments, custom listeners, player predicates and unsupported thread or inventory contexts retain the full scan. Original predicate checks and advancement grants remain in place.

**Passenger and viewer tracking.** The entity constructor stores a transient byte identifying inherited passenger and ID accessors. Empty passengers and already-tracked viewers have guarded shortcuts. Overrides and unrecognized viewer maps retain the normal checks. No passenger lists or per-player tracking decisions are cached.

**Dropped-item lifetime.** The default rate is read directly only for exact supported entity, item stack and mirror types, an empty ordinary EnumMap of overrides and four known vanilla item classes. All other cases perform the material lookup. Changes to live despawn configuration are observed on the next call.

**RGB chat colors (optional).** ChatHexColor formats values from 0 through 0xFFFFFF directly as six uppercase hexadecimal digits with a leading #. The method uses a local character array. Negative and larger values keep the original minimum-width formatting. Named colors and parsing are unchanged.

## Verification

The build checks 11 integration call sites in the assembled JAR. The regression suite also covers the following cases.

| Test | Coverage |
| --- | --- |
| VerifyNbt | 2,106,703 checks against the earlier scan and independent map and tag comparisons, including collisions, mutable values and serialized trees |
| ExtraCases | 168,392 comparisons with callbacks that mutate the tables |
| CheckInventory | 514,530 checks and 4,591 ordered comparisons using 1,004 bundled criteria, all 976 registered items, empty stacks, tag changes, listener mutations and fallback cases |
| InventoryCallbacks | Six comparisons against a HashSet for changes on the last two predicates, in-place item replacement and nested grants |
| HotCheck | 45,028 checks using detached entities and synthetic viewer maps, including passenger changes and live rate overrides |
| CtorProbe | 2,954 checks covering constructor initialization, overridden accessors, all 976 items and custom hash callbacks |
| HexCheck (optional) | Verifies the loaded class on both runtimes and compares every 24-bit RGB value in the output against String.format. Also covers all 16 named colors, parsing, boundary values across installed locales, random inputs and concurrent calls. |
| HexWire (optional) | Compares 128 synthetic player list header and footer packets byte for byte between the input and output, both before and after compression. Checks decompression and 512 concurrent serializations on each runtime. |

The entity tests use reflection and the JDK's internal Unsafe API to create detached fixtures. Unsafe is confined to the tests. The regression suite does not start a multiplayer server or exercise third-party plugins. Validate plugin compatibility, login and world behavior on a disposable instance before deployment. These checks do not predict production tick time.
