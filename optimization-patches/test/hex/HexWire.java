import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import net.minecraft.server.v1_16_R3.*;

/** Serialize synthetic player-list headers and footers through the release NMS code. */
public final class HexWire implements AutoCloseable {
    static final java.io.PrintStream LOG = System.out;
    static final String[] NAMES = {"plain", "named", "short", "gradient", "mixed", "outside", "large", "tab"};
    static final int[] COUNTS = {0, 60, 6, 60, 60, 6, 240, 39};
    static final int N = 16;
    static final int PACKET_ID = 83;
    final PacketPlayOutPlayerListHeaderFooter[][] fixtures = new PacketPlayOutPlayerListHeaderFooter[NAMES.length][N];
    final PacketDataSerializer data = new PacketDataSerializer(Unpooled.buffer(49152));
    final EmbeddedChannel compressor = new EmbeddedChannel(new PacketCompressor(256));
    final EmbeddedChannel decompressor = new EmbeddedChannel(new PacketDecompressor(256));

    static void need(boolean ok, String field) {
        if (!ok) throw new AssertionError(field);
    }

    static IChatBaseComponent line(String label, String name, int count, int seed) {
        ChatComponentText line = new ChatComponentText(label + " • Щит " + seed + " \"\\\n");
        final String letters = "Абв градус ° 123 #<&> ";
        for (int i = 0; i < count; i++) {
            int rgb = (i * 0x07830B + seed * 0x09F2B1 + (seed ^ i) * 0x20503) & 0xFFFFFF;
            if (i < 3) rgb = new int[] {0, 0x00ff01, 0xffffff}[i];
            boolean named = name.equals("named") || name.equals("mixed") && (i & 1) == 0;
            if (name.equals("outside")) rgb |= (i & 1) == 0 ? 0x80000000 : 0x01000000;
            ChatHexColor color = named ? ChatHexColor.a(EnumChatFormat.AQUA) : ChatHexColor.a(rgb);
            ChatModifier style = ChatModifier.a.setColor(color);
            if (i % 7 == 0) style = style.setBold(true).setItalic(false);
            if (i % 9 == 0) style = style.setUnderline(true);
            if (i % 23 == 0) style = style.setInsertion("Испытание " + i);
            line.addSibling(new ChatComponentText(String.valueOf(letters.charAt((i + seed) % letters.length())))
                    .setChatModifier(style));
        }
        return line;
    }

    HexWire() {
        need(EnumProtocol.PLAY.a(EnumProtocolDirection.CLIENTBOUND, new PacketPlayOutPlayerListHeaderFooter())
                == PACKET_ID, "player list packet ID");
        for (int k = 0; k < NAMES.length; k++) {
            for (int i = 0; i < N; i++) {
                var p = new PacketPlayOutPlayerListHeaderFooter();
                p.header = line("Заголовок", NAMES[k], COUNTS[k] * 2 / 3, i);
                p.footer = line("Подвал", NAMES[k], COUNTS[k] / 3, i + 17);
                fixtures[k][i] = p;
            }
        }
    }

    void encode(int k, int i) throws Exception {
        data.clear();
        data.d(PACKET_ID);
        fixtures[k][i].b(data);
    }

    ByteBuf compress() {
        need(compressor.writeOutbound(data.retainedDuplicate()), "compression");
        ByteBuf wire = compressor.readOutbound();
        need(wire != null && wire.isReadable(), "empty wire");
        return wire;
    }

    byte[] verify() throws Exception {
        ByteArrayOutputStream golden = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(golden)) {
            for (int k = 0; k < NAMES.length; k++) {
                int rawTotal = 0, wireTotal = 0;
                for (int i = 0; i < N; i++) {
                    encode(k, i);
                    byte[] raw = ByteBufUtil.getBytes(data);
                    need(raw[0] == PACKET_ID && raw.length > 10, "raw packet");
                    ByteBuf frame = compress();
                    byte[] wire = ByteBufUtil.getBytes(frame);
                    need(decompressor.writeInbound(frame), "decompression");
                    ByteBuf decoded = decompressor.readInbound();
                    try {
                        need(Arrays.equals(raw, ByteBufUtil.getBytes(decoded)), "wire round trip");
                    } finally { decoded.release(); }
                    need(data.refCnt() == 1, "retained data");
                    output.writeInt(raw.length);
                    output.write(raw);
                    output.writeInt(wire.length);
                    output.write(wire);
                    rawTotal += raw.length;
                    wireTotal += wire.length;
                }
                int rgbCount = NAMES[k].equals("named") ? 0 : NAMES[k].equals("mixed") ? COUNTS[k] / 2 : COUNTS[k];
                LOG.printf(Locale.ROOT, "WIRE %s messages=%d rgbComponents=%d raw=%d compressed=%d%n",
                           NAMES[k], N, rgbCount, rawTotal, wireTotal);
            }
        }
        return golden.toByteArray();
    }

    void concurrent() throws Exception {
        byte[][] expected = new byte[N][];
        for (int i = 0; i < N; i++) {
            encode(3, i);
            expected[i] = ByteBufUtil.getBytes(data);
        }
        var executor = Executors.newFixedThreadPool(4);
        try {
            var tasks = new ArrayList<Callable<Integer>>();
            for (int t = 0; t < 4; t++) {
                tasks.add(() -> {
                    var local = new PacketDataSerializer(Unpooled.buffer(16384));
                    try {
                        for (int k = 0; k < 128; k++) {
                            int i = k % N;
                            local.clear();
                            local.d(PACKET_ID);
                            fixtures[3][i].b(local);
                            need(Arrays.equals(expected[i], ByteBufUtil.getBytes(local)), "parallel bytes");
                        }
                    } finally { local.release(); }
                    return 128;
                });
            }
            int sum = 0;
            for (var result : executor.invokeAll(tasks)) sum += result.get();
            need(sum == 512, "missing concurrent packets");
        } finally { executor.shutdownNow(); }
    }

    @Override public void close() {
        need(data.refCnt() == 1 && data.release(), "data release");
        need(!compressor.finishAndReleaseAll() && !decompressor.finishAndReleaseAll(), "trailing frames");
    }

    public static void main(String[] args) throws Exception {
        need(args.length == 2, "HexWire <base|hex> <reference-file>");
        String sha = HexCheck.identify(args[0]);
        Path file = Path.of(args[1]);
        // Server initialization redirects the console. Keep assertion failures visible to the driver.
        var err = System.err;
        try {
            DispenserRegistry.init();
        } finally {
            System.setOut(LOG);
            System.setErr(err);
        }
        byte[] output;
        try (var test = new HexWire()) {
            output = test.verify();
            test.concurrent();
        }
        if (args[0].equals("base")) {
            Files.write(file, output, StandardOpenOption.CREATE_NEW);
        } else {
            need(Arrays.equals(output, Files.readAllBytes(file)), "raw and compressed baseline");
        }
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(output));
        LOG.printf(Locale.ROOT, "HEX WIRE PASS %s packets=%d concurrent=512 bytes=%d digest=%s class=%s%n",
                   args[0], N * NAMES.length, output.length, digest, sha);
    }
}
