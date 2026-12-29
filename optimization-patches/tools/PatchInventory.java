import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.security.*;
import java.util.zip.*;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.*;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.*;
import static org.bukkit.craftbukkit.libs.org.objectweb.asm.Opcodes.*;

/**
 * Leaves each vanilla check, grant and event in place. Adds secondary indexes
 * to only the freshly created inventory listener sets and only the inventory path.
 */
public final class PatchInventory {
    static final String N = "net/minecraft/server/v1_16_R3/";
    static final String BASE = N + "CriterionTriggerAbstract";
    static final String TRIGGER = N + "CriterionTriggerInventoryChanged";
    static final String RULE = TRIGGER + "$a";
    static final String HELPER = N + "HwInventorySet";
    static final String PLAYER = "L" + N + "EntityPlayer;";
    static final String INVENTORY = "L" + N + "PlayerInventory;";
    static final String STACK = "L" + N + "ItemStack;";
    static final String PREDICATE = "Ljava/util/function/Predicate;";
    static final String LABEL = "hwParsedKey";

    static void ensure(boolean test, String what) {
        if (!test) throw new IllegalStateException(what);
    }
    static String sha(Path p) throws Exception {
        try (InputStream in = Files.newInputStream(p)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), d));
            return HexFormat.of().formatHex(d.digest());
        }
    }

    static MethodNode method(ClassNode n, String name, String desc) {
        var list = n.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc)).toList();
        ensure(list.size() == 1, n.name + "." + name + desc);
        return list.get(0);
    }
    static MethodInsnNode call(MethodNode m, String owner, String name, String desc) {
        MethodInsnNode match = null;
        for (AbstractInsnNode n : m.instructions) {
            if (n instanceof MethodInsnNode x && x.owner.equals(owner) && x.name.equals(name) && x.desc.equals(desc)) {
                ensure(match == null, "duplicate call " + name);
                match = x;
            }
        }
        ensure(match != null, "missing " + name);
        return match;
    }
    static void base(ClassNode cls) {
        MethodNode create = method(cls, "lambda$a$0", "(L" + BASE + ";)Ljava/util/Set;");
        MethodInsnNode original = call(create, "com/google/common/collect/Sets", "newHashSet", "()Ljava/util/HashSet;");
        ensure(original.getOpcode() == INVOKESTATIC, "not static");
        create.instructions.insertBefore(original, new VarInsnNode(ALOAD, 0));
        create.instructions.set(original, new MethodInsnNode(INVOKESTATIC, HELPER, "create", "(L" + BASE + ";)Ljava/util/HashSet;", false));

        MethodNode scan = method(cls, "a", "(" + PLAYER + PREDICATE + ")V");
        MethodInsnNode iterator = call(scan, "java/util/Set", "iterator", "()Ljava/util/Iterator;");
        ensure(iterator.getOpcode() == INVOKEINTERFACE, "set iterator");
        scan.instructions.insertBefore(iterator, new VarInsnNode(ALOAD, 2));
        scan.instructions.set(iterator, new MethodInsnNode(INVOKESTATIC, HELPER, "select", "(Ljava/util/Set;" + PREDICATE + ")Ljava/util/Iterator;", false));
    }
    static void trigger(ClassNode cls) {
        String desc = "(Lcom/google/gson/JsonObject;L" + N + "CriterionConditionEntity$b;L" + N + "LootDeserializationContext;)L" + RULE + ";";
        MethodNode parse = method(cls, "b", desc);
        String parsed = "[L" + N + "CriterionConditionItem;";
        String range = "L" + N + "CriterionConditionValue$IntegerRange;";
        MethodInsnNode ctor = call(parse, RULE, "<init>", "(L" + N + "CriterionConditionEntity$b;" + range.repeat(3) + parsed + ")V");
        ensure(ctor.getPrevious() instanceof VarInsnNode arr && arr.var == 8 && arr.getOpcode() == ALOAD &&
                ctor.getNext().getOpcode() == ARETURN, "unexpected JSON parser");
        // The JSON-created array was allocated inside the parser, unlike public constructors.
        InsnList post = new InsnList();
        post.add(new InsnNode(DUP));
        post.add(new VarInsnNode(ALOAD, 8));
        post.add(new MethodInsnNode(INVOKESTATIC, HELPER, "parsed", "(L" + RULE + ";" + parsed + ")V", false));
        parse.instructions.insert(ctor, post);

        MethodNode scan = method(cls, "a", "(" + PLAYER + INVENTORY + STACK + "III)V");
        MethodInsnNode evaluate = call(scan, TRIGGER, "a", "(" + PLAYER + PREDICATE + ")V");
        ensure(evaluate.getPrevious() instanceof InvokeDynamicInsnNode test && test.name.equals("test"), "unexpected predicate");
        InsnList before = new InsnList();
        for (int i = 0; i <= 3; i++) before.add(new VarInsnNode(ALOAD, i));
        before.add(new MethodInsnNode(INVOKESTATIC, HELPER, "scan",
            "(" + PREDICATE + "L" + TRIGGER + ";" + PLAYER + INVENTORY + STACK + ")" + PREDICATE, false));
        scan.instructions.insertBefore(evaluate, before);
    }
    static void edit(ZipFile jar, Path out, String name) throws Exception {
        byte[] raw = jar.getInputStream(jar.getEntry(name + ".class")).readAllBytes();
        ClassReader reader = new ClassReader(raw);
        ClassNode cls = new ClassNode();
        reader.accept(cls, 0);
        ensure(name.equals(cls.name), name);
        if (name.equals(BASE)) base(cls);
        else if (name.equals(TRIGGER)) trigger(cls);
        else {
            ensure(name.equals(RULE) && cls.fields.stream().noneMatch(f -> f.name.equals(LABEL)), "field already present");
            cls.fields.add(new FieldNode(ACC_PRIVATE | ACC_TRANSIENT | ACC_SYNTHETIC, LABEL, "Ljava/lang/Object;", null, null));
        }
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        Path dest = out.resolve(name + ".class");
        Files.createDirectories(dest.getParent());
        Files.write(dest, writer.toByteArray(), StandardOpenOption.CREATE_NEW);
        System.out.println("Inventory patch " + name + " " + sha(dest));
    }
    public static void main(String[] args) throws Exception {
        Path core = Path.of(args[0]), out = Path.of(args[1]);
        // The build driver checks the input fingerprint before any code is run.
        try (ZipFile jar = new ZipFile(core.toFile())) {
            for (String name : List.of(BASE, TRIGGER, RULE)) edit(jar, out, name);
        }
    }
}
