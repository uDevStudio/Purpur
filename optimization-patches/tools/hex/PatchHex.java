import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.ZipFile;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassReader;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassVisitor;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.ClassWriter;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.Label;
import org.bukkit.craftbukkit.libs.org.objectweb.asm.MethodVisitor;
import static org.bukkit.craftbukkit.libs.org.objectweb.asm.Opcodes.*;

/** Generate one overlay class from a pinned, unmodified Purpur 1.16.5 color class. */
public final class PatchHex {
    static final String CLS = "net/minecraft/server/v1_16_R3/ChatHexColor";
    static final String BASE = "203ac65b40938653862c1d097670e86b6096fc2869cdcdc1c7cda61dcd960040";

    static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    static void need(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    static void writeFastPath(MethodVisitor mv) {
        Label fallback = new Label();
        // The public factory accepts any int. Leave negative and >24-bit values to the
        // original formatter, whose field width is a minimum.
        mv.visitVarInsn(ALOAD, 0);
        mv.visitFieldInsn(GETFIELD, CLS, "rgb", "I");
        mv.visitIntInsn(BIPUSH, 24);
        mv.visitInsn(IUSHR);
        mv.visitJumpInsn(IFNE, fallback);
        mv.visitIntInsn(BIPUSH, 7);
        mv.visitIntInsn(NEWARRAY, T_CHAR);
        mv.visitVarInsn(ASTORE, 1);
        mv.visitVarInsn(ALOAD, 1);
        mv.visitInsn(ICONST_0);
        mv.visitIntInsn(BIPUSH, '#');
        mv.visitInsn(CASTORE);
        // Emit six uppercase hexadecimal digits into a call-local buffer.
        for (int i = 0; i < 6; i++) {
            mv.visitVarInsn(ALOAD, 1);
            mv.visitIntInsn(BIPUSH, i + 1);
            mv.visitLdcInsn("0123456789ABCDEF");
            mv.visitVarInsn(ALOAD, 0);
            mv.visitFieldInsn(GETFIELD, CLS, "rgb", "I");
            if (i < 5) {
                mv.visitIntInsn(BIPUSH, 20 - 4 * i);
                mv.visitInsn(IUSHR);
            }
            mv.visitIntInsn(BIPUSH, 15);
            mv.visitInsn(IAND);
            mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "charAt", "(I)C", false);
            mv.visitInsn(CASTORE);
        }
        mv.visitTypeInsn(NEW, "java/lang/String");
        mv.visitInsn(DUP);
        mv.visitVarInsn(ALOAD, 1);
        mv.visitMethodInsn(INVOKESPECIAL, "java/lang/String", "<init>", "([C)V", false);
        mv.visitInsn(ARETURN);
        mv.visitLabel(fallback);
        mv.visitFrame(F_SAME, 0, null, 0, null);
    }

    static byte[] patch(byte[] original) throws Exception {
        need(sha(original).equals(BASE), "unrecognized ChatHexColor.class");
        var reader = new ClassReader(original);
        need(CLS.equals(reader.getClassName()), "wrong class");
        var writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] changed = new int[1];
        reader.accept(new ClassVisitor(ASM7, writer) {
            @Override
            public MethodVisitor visitMethod(int flags, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor out = super.visitMethod(flags, name, desc, signature, exceptions);
                if (!name.equals("c") || !desc.equals("()Ljava/lang/String;")) return out;
                need(flags == ACC_PRIVATE && ++changed[0] == 1, "unexpected method");
                return new MethodVisitor(ASM7, out) {
                    @Override public void visitCode() {
                        super.visitCode();
                        writeFastPath(mv);
                    }
                };
            }
        }, 0);
        need(changed[0] == 1, "missing method");
        return writer.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        need(args.length == 2, "PatchHex <input.jar> <new-classes-directory>");
        byte[] source;
        try (ZipFile jar = new ZipFile(args[0]);
             InputStream in = jar.getInputStream(jar.getEntry(CLS + ".class"))) {
            source = in.readAllBytes();
        }
        byte[] body = patch(source);
        Path output = Path.of(args[1]).resolve(CLS + ".class");
        Files.createDirectories(output.getParent());
        Files.write(output, body, StandardOpenOption.CREATE_NEW);
        System.out.println("HEX PATCH input=" + sha(source) + " class=" + sha(body) + " size=" + body.length);
    }
}
