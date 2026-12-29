import java.nio.file.Path;
import java.util.zip.ZipFile;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassReader;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.Opcodes;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.ClassNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.MethodInsnNode;

/** Make sure the tested helpers are actually wired into the assembled runtime. */
public final class VerifyHooks {
    private static final String NMS = "net/minecraft/server/v1_16_R3/";
    private static final String TRACKING = "hw/purpur/patch/TrackingPassengers";
    private static final String INVENTORY = NMS + "HwInventorySet";
    private static final String TRIGGER = NMS + "CriterionTriggerInventoryChanged";
    private static final String BASE = NMS + "CriterionTriggerAbstract";
    private final ZipFile jar;
    private int checks;

    private VerifyHooks(ZipFile jar) {
        this.jar = jar;
    }

    private void check(String owner, String method, String target, String name) throws Exception {
        ClassNode node = new ClassNode();
        try (var input = jar.getInputStream(jar.getEntry(owner + ".class"))) {
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        int matches = 0;
        for (var body : node.methods) {
            if (!body.name.equals(method)) continue;
            for (var instruction : body.instructions) {
                if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC
                        && call.owner.equals(target) && call.name.equals(name)) {
                    matches++;
                }
            }
        }
        if (matches != 1) throw new AssertionError(owner + "." + method + " -> " + name + " count " + matches);
        checks++;
    }

    private void verify() throws Exception {
        check(NMS + "NBTTagCompound", "equals", "hw/purpur/patch/NbtCompoundMapComparison", "equal");
        check("hw/purpur/patch/NbtCompoundMapComparison", "equal",
                "it/unimi/dsi/fastutil/objects/HwNbtEntries", "equal");
        check(BASE, "lambda$a$0", INVENTORY, "create");
        check(BASE, "a", INVENTORY, "select");
        check(TRIGGER, "b", INVENTORY, "parsed");
        check(TRIGGER, "a", INVENTORY, "scan");
        check(NMS + "Entity", "<init>", TRACKING, "vanillaMethods");
        check(NMS + "Entity", "getPlayersInTrackRange", TRACKING, "forTracking");
        check(NMS + "PlayerChunkMap$EntityTracker", "b", TRACKING, "forTracking");
        check(NMS + "PlayerChunkMap$EntityTracker", "updatePlayer", TRACKING, "alreadyTracking");
        check(NMS + "EntityItem", "getDespawnRate", NMS + "HwHotOps", "despawn");
        System.out.println("HOOKS PASS sites=" + checks);
    }

    public static void main(String[] args) throws Exception {
        try (ZipFile jar = new ZipFile(Path.of(args[0]).toFile())) {
            new VerifyHooks(jar).verify();
        }
    }
}
