import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassReader;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassWriter;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.Opcodes;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.AbstractInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.ClassNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.FieldInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.FieldNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.InsnList;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.InsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.MethodInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.MethodNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.VarInsnNode;

/** Materialize tracking traits once and use the guarded dropped-item lookup. */
public final class PatchEntities implements Opcodes {
    private static final String NMS = "net/minecraft/server/v1_16_R3/";
    private static final String ENTITY = NMS + "Entity";
    private static final String TRACKING = "hw/purpur/patch/TrackingPassengers";
    private static final String TRAITS = "hw$trackingTraits";
    private static final String CALCULATE = "(Ljava/lang/Class;)I";

    private static void require(boolean valid, String context) {
        if (!valid) throw new IllegalStateException("Unexpected layout in " + context);
    }

    private static ClassNode read(Path root, String name) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(Files.readAllBytes(root.resolve(name + ".class"))).accept(node, 0);
        require(node.name.equals(name), name);
        return node;
    }

    private static MethodNode method(ClassNode cls, String name, String descriptor) {
        var matches = cls.methods.stream()
                .filter(m -> m.name.equals(name) && (descriptor == null || m.desc.equals(descriptor))).toList();
        require(matches.size() == 1, cls.name + "." + name);
        return matches.get(0);
    }

    private static void instrumentTracking(ClassNode entity, ClassNode tracking) {
        require(entity.fields.stream().noneMatch(f -> f.name.equals(TRAITS)), ENTITY);
        entity.fields.add(new FieldNode(ACC_PUBLIC | ACC_FINAL | ACC_SYNTHETIC | ACC_TRANSIENT, TRAITS, "B", null, null));
        MethodNode init = method(entity, "<init>", null);
        MethodNode calculate = method(tracking, "vanillaMethods", CALCULATE);
        require(calculate.access == (ACC_PRIVATE | ACC_STATIC), "vanillaMethods");
        calculate.access = ACC_PUBLIC | ACC_STATIC | ACC_SYNTHETIC;

        int initializers = 0;
        for (AbstractInsnNode insn : init.instructions.toArray()) {
            if (!(insn instanceof FieldInsnNode field) || field.getOpcode() != PUTFIELD
                    || !field.name.equals("passengers") || !field.owner.equals(ENTITY)) continue;
            InsnList code = new InsnList();
            code.add(new VarInsnNode(ALOAD, 0));
            code.add(new VarInsnNode(ALOAD, 0));
            code.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false));
            code.add(new MethodInsnNode(INVOKESTATIC, TRACKING, calculate.name, CALCULATE, false));
            code.add(new InsnNode(I2B));
            code.add(new FieldInsnNode(PUTFIELD, ENTITY, TRAITS, "B"));
            init.instructions.insert(field, code);
            initializers++;
        }
        require(initializers == 1, "entity constructor");

        for (String name : List.of("forTracking", "alreadyTracking")) {
            MethodNode target = method(tracking, name, null);
            int edits = 0;
            for (AbstractInsnNode insn : target.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call) || call.getOpcode() != INVOKESTATIC
                        || !call.owner.equals(TRACKING) || !call.name.equals(calculate.name)
                        || !call.desc.equals(CALCULATE)) continue;
                require(call.getPrevious() instanceof MethodInsnNode get && get.owner.equals("java/lang/Object")
                        && get.name.equals("getClass") && get.desc.equals("()Ljava/lang/Class;")
                        && get.getOpcode() == INVOKEVIRTUAL, name);
                target.instructions.remove(call.getPrevious());
                target.instructions.set(call, new FieldInsnNode(GETFIELD, ENTITY, TRAITS, "B"));
                edits++;
            }
            require(edits == 1, name);
        }
    }

    private static void instrumentDespawn(ClassNode drop) {
        MethodNode rate = method(drop, "getDespawnRate", "()I");
        require(rate.tryCatchBlocks.isEmpty() && rate.access == ACC_PUBLIC, rate.name);
        rate.instructions.clear();
        rate.localVariables.clear();
        rate.instructions.add(new VarInsnNode(ALOAD, 0));
        rate.instructions.add(new MethodInsnNode(INVOKESTATIC, NMS + "HwHotOps", "despawn", "(L" + drop.name + ";)I", false));
        rate.instructions.add(new InsnNode(IRETURN));
    }

    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]);
        Path output = Path.of(args[1]);
        ClassNode entity = read(input, ENTITY);
        ClassNode tracking = read(input, TRACKING);
        ClassNode drop = read(input, NMS + "EntityItem");
        instrumentTracking(entity, tracking);
        instrumentDespawn(drop);
        for (ClassNode cls : List.of(entity, tracking, drop)) {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cls.accept(writer);
            Path dest = output.resolve(cls.name + ".class");
            Files.createDirectories(dest.getParent());
            Files.write(dest, writer.toByteArray(), StandardOpenOption.CREATE_NEW);
        }
    }
}
