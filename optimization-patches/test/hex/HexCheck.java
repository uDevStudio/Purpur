import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import net.minecraft.server.v1_16_R3.ChatHexColor;
import net.minecraft.server.v1_16_R3.EnumChatFormat;

/** Check the actual color class loaded from the input or the assembled runtime. */
public final class HexCheck {
    static final String ORIGINAL = "203ac65b40938653862c1d097670e86b6096fc2869cdcdc1c7cda61dcd960040";
    static final String PATCHED = "4be259349ea29af72edbacec1a9ac9ebaff213ad469ae8738b8db7a52af7f264";
    static final String FORMAT = "#%06X";
    static final int[] BOUNDARY = {Integer.MIN_VALUE, -0x1000001, -0x1000000, -256, -1, 0, 1, 9, 10, 15, 16,
            0xff, 0x100, 0xfff, 0x1000, 0xffff, 0x10000, 0xabcde, 0xfedcb, 0xfffff,
            0x100000, 0xABCDEF, 0xFFFFFE, 0xFFFFFF, 0x1000000, 0xfffffff, 0x10000000, Integer.MAX_VALUE};

    static void need(boolean ok, String field) {
        if (!ok) throw new AssertionError(field);
    }

    static String identify(String requested) throws Exception {
        byte[] raw;
        try (InputStream input = ChatHexColor.class.getResourceAsStream("ChatHexColor.class")) {
            raw = input.readAllBytes();
        }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        need(sha.equals(switch (requested) {
            case "base" -> ORIGINAL;
            case "hex" -> PATCHED;
            default -> throw new IllegalArgumentException("base or hex");
        }), "runtime color class " + sha);
        need(ChatHexColor.class.getDeclaredFields().length == 5, "color fields");
        return sha;
    }

    static void check(int rgb, String expected) {
        ChatHexColor color = ChatHexColor.a(rgb);
        if (color.name != null || color.format != null || !expected.equals(color.b()) || !expected.equals(color.toString()))
            throw new AssertionError(rgb + " expected " + expected + " actual " + color.b());
    }

    static int localeChecks() {
        Locale previous = Locale.getDefault(Locale.Category.FORMAT);
        int checks = 0;
        try {
            for (Locale locale : Locale.getAvailableLocales()) {
                Locale.setDefault(Locale.Category.FORMAT, locale);
                for (int color : BOUNDARY) {
                    check(color, String.format(FORMAT, color));
                    checks++;
                }
            }
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous);
        }
        return checks;
    }

    static int names() {
        int count = 0;
        for (EnumChatFormat fmt : EnumChatFormat.values()) {
            ChatHexColor named = ChatHexColor.a(fmt);
            if (fmt.e() == null) {
                need(named == null, "unmapped format");
                continue;
            }
            need(named.name != null && named.name.equals(named.b()) && named.format == fmt, "named color");
            need(named.name.equals(named.toString()) && ChatHexColor.a(named.name) == named, "named parse");
            need(named.equals(ChatHexColor.a(fmt.e().intValue())), "named equality");
            count++;
        }
        need(count == 16, "named colors");
        return count;
    }

    static int parsing() {
        String[] cases = {"", "#", "#0", "#+00Af", "#-0", "#-1", "#abc", "#0aBC00", "#0000000",
                "#abcdef1", "#7fffffff", "#80000000", "#FFFFFFFF", "#-80000000", "#invalid",
                "red", "RED", "blue", "#１２３４５６", "#123456 ", " #123456"};
        for (String token : cases) {
            ChatHexColor actual = ChatHexColor.a(token);
            if (!token.startsWith("#")) {
                if (actual != null) need(actual.name != null && actual.b().equals(token), "color name");
                continue;
            }
            try {
                int parsed = Integer.parseInt(token.substring(1), 16);
                need(actual != null && actual.b().equals(String.format(FORMAT, parsed)), "parsed color");
            } catch (NumberFormatException ignored) {
                need(actual == null, "malformed parse");
            }
        }
        return cases.length;
    }

    static int concurrent() throws Exception {
        var executor = Executors.newFixedThreadPool(4);
        int rounds = 8192;
        try {
            var tasks = new ArrayList<Callable<Integer>>();
            ChatHexColor shared = ChatHexColor.a(0x01A0B0);
            for (int i = 0; i < 8; i++) {
                int index = i;
                tasks.add(() -> {
                    Random random = new Random(91L + index);
                    for (int j = 0; j < rounds; j++) {
                        int value = random.nextInt();
                        if ((j & 3) != 0) value &= 0xffffff;
                        check(value, String.format(FORMAT, value));
                        need(shared.b().equals("#01A0B0") && shared.toString().equals("#01A0B0"), "shared");
                    }
                    return rounds;
                });
            }
            int total = 0;
            for (var future : executor.invokeAll(tasks)) total += future.get();
            return total;
        } finally {
            executor.shutdownNow();
        }
    }

    static long full() {
        long count = 0;
        for (int rgb = 0; rgb <= 0xFFFFFF; rgb++) {
            check(rgb, String.format(FORMAT, rgb));
            count++;
        }
        return count;
    }

    public static void main(String[] args) throws Exception {
        need(args.length == 1, "HexCheck <base|hex>");
        String sha = identify(args[0]);
        int n = names();
        int cases = parsing();
        int locales = localeChecks();
        int parallel = concurrent();
        int randomCount = 100000;
        Random random = new Random(1337);
        for (int i = 0; i < randomCount; i++) {
            int rgb = random.nextInt();
            if (i % 2 == 0) rgb &= 0xffffff;
            check(rgb, String.format(FORMAT, rgb));
        }
        long rgb = args[0].equals("hex") ? full() : 0;
        System.out.printf(Locale.ROOT,
                "HEX CHECK PASS %s rgb=%d named=%d parsing=%d localeCases=%d concurrent=%d random=%d class=%s%n",
                args[0], rgb, n, cases, locales, parallel, randomCount, sha);
    }
}
