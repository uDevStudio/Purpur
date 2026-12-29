import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassReader;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassWriter;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.Opcodes;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.AbstractInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.ClassNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.MethodInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.MethodNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.FieldInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.InsnList;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.JumpInsnNode;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.tree.VarInsnNode;

/** Install just the NBT and tracking hooks on the unmodified 1171 runtime. */
public final class InstallHooks {
    private static void patch(Path sourcePath, Path destination, String expectedHash,
                              String methodName, String methodDescriptor, String oldOwner,
                              String oldName, String oldDescriptor, String newOwner, String newName,
                              String newDescriptor, int oldOpcode) throws Exception {
        byte[] source = Files.readAllBytes(sourcePath);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source));
        if (!hash.equals(expectedHash)) {
            throw new IllegalArgumentException("Unrecognised " + sourcePath.getFileName());
        }
        ClassReader reader = new ClassReader(source);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        MethodNode target = type.methods.stream()
                .filter(m -> m.name.equals(methodName) && m.desc.equals(methodDescriptor))
                .findFirst().orElseThrow();
        int replacements = 0;
        for (AbstractInsnNode instruction : target.instructions) {
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == oldOpcode
                    && call.owner.equals(oldOwner) && call.name.equals(oldName) && call.desc.equals(oldDescriptor)) {
                call.setOpcode(Opcodes.INVOKESTATIC);
                call.owner = newOwner;
                call.name = newName;
                call.desc = newDescriptor;
                replacements++;
            }
        }
        if (replacements != 1) {
            throw new IllegalStateException("Expected one call to " + oldName + " in " + methodName);
        }
        ClassWriter writer = new ClassWriter(reader, 0);
        type.accept(writer);
        Files.write(destination, writer.toByteArray());
    }

    // This operates on the SHA-pinned EntityTracker immediately after the passenger edit.
    private static void patchExistingViewers(Path tracker) throws Exception {
        String nms = "net/minecraft/server/v1_16_R3/";
        ClassReader reader = new ClassReader(Files.readAllBytes(tracker));
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        MethodNode update = type.methods.stream().filter(m -> m.name.equals("updatePlayer")
                && m.desc.equals("(L" + nms + "EntityPlayer;)V")).findFirst().orElseThrow();
        int replacements = 0;
        for (AbstractInsnNode node : update.instructions.toArray()) {
            if (!(node instanceof JumpInsnNode jump) || jump.getOpcode() != Opcodes.IFNE
                    || !(jump.getPrevious() instanceof VarInsnNode flag)
                    || flag.getOpcode() != Opcodes.ILOAD || flag.var != 10) continue;
            AbstractInsnNode next = jump.getNext();
            while (next != null && next.getOpcode() < 0) next = next.getNext();
            if (next == null || next.getOpcode() != Opcodes.NEW) continue;
            // Only reached in range and when attachedToPlayer is false. Leave that
            // local false and go to the existing removeQueue cleanup. The far branch,
            // player visibility, new tracking and all packet creation stay in place.
            InsnList code = new InsnList();
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "tracker", "L" + nms + "Entity;"));
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "trackedPlayerMap", "Ljava/util/Map;"));
            code.add(new VarInsnNode(Opcodes.ALOAD, 1));
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "hw/purpur/patch/TrackingPassengers",
                    "alreadyTracking", "(L" + nms + "Entity;Ljava/util/Map;L" + nms + "EntityPlayer;)Z", false));
            code.add(new JumpInsnNode(Opcodes.IFNE, jump.label));
            update.instructions.insert(jump, code);
            replacements++;
        }
        if (replacements != 1) throw new IllegalStateException("Unexpected viewer branch");
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        Files.write(tracker, writer.toByteArray());
    }

    public static void main(String[] args) throws Exception {
        Path original = Path.of(args[0]);
        Path output = Path.of(args[1]);
        String entity = "net/minecraft/server/v1_16_R3/Entity";
        String pooledSet = "com/destroystokyo/paper/util/misc/PooledLinkedHashSets$PooledObjectLinkedOpenHashSet";
        String objects = "(Ljava/lang/Object;Ljava/lang/Object;)Z";
        patch(original.resolve("Entity.class"), output.resolve("Entity.class"),
                "780b4d87e6d509024f9021ea2f0d386657a04109f32946dab86f4c5d9900921a",
                "getPlayersInTrackRange", "()L" + pooledSet + ";",
                entity, "getAllPassengers", "()Ljava/util/Collection;",
                "hw/purpur/patch/TrackingPassengers", "forTracking", "(L" + entity + ";)Ljava/util/Collection;",
                Opcodes.INVOKEVIRTUAL);
        String tracker = "PlayerChunkMap$EntityTracker.class";
        patch(original.resolve(tracker), output.resolve(tracker),
                "fc892cd628c14585ee9cac292222a28ea407489bce69d496f89772c8e2bd9aa6",
                "b", "()I", entity, "getAllPassengers", "()Ljava/util/Collection;",
                "hw/purpur/patch/TrackingPassengers", "forTracking", "(L" + entity + ";)Ljava/util/Collection;",
                Opcodes.INVOKEVIRTUAL);
        patchExistingViewers(output.resolve(tracker));
        patch(original.resolve("NBTTagCompound.class"), output.resolve("NBTTagCompound.class"),
                "ed34dfd49809991205d580ad11b275f415d58a0c71a704d3058bc405c51932c8",
                "equals", "(Ljava/lang/Object;)Z",
                "java/util/Objects", "equals", objects,
                "hw/purpur/patch/NbtCompoundMapComparison", "equal", objects, Opcodes.INVOKESTATIC);
    }
}
