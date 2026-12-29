package hw.purpur.patch;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.HwNbtEntries;
import java.util.Objects;

public final class NbtCompoundMapComparison {
    private NbtCompoundMapComparison() {}

    public static boolean equal(Object left, Object right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null || left.getClass() != Object2ObjectOpenHashMap.class
                || right.getClass() != Object2ObjectOpenHashMap.class) {
            return Objects.equals(left, right);
        }
        Object2ObjectOpenHashMap<?, ?> first = (Object2ObjectOpenHashMap<?, ?>) left;
        Object2ObjectOpenHashMap<?, ?> second = (Object2ObjectOpenHashMap<?, ?>) right;
        return HwNbtEntries.equal(first, second);
    }
}
