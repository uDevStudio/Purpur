package it.unimi.dsi.fastutil.objects;

import java.util.Objects;

/**
 * Reference scan from the earlier comparison helper. Used in tests only.
 * Retain its exact evaluation order for callbacks that mutate the input maps.
 */
public final class HwNbtControl {
    private HwNbtControl() {}

    public static boolean equal(Object2ObjectOpenHashMap<?, ?> first, Object2ObjectOpenHashMap<?, ?> second) {
        if (first.size != second.size || first.containsNullKey != second.containsNullKey) {
            return false;
        }
        int remaining = second.size;
        if (remaining == 0) return true;
        Object[] left = first.value;
        Object[] right = second.value;
        Object[] own = first.key;
        Object[] other = second.key;
        int n = left.length - 1;
        int m = right.length - 1;
        // A table that is being resized cannot provide a reliable equal result.
        if (own.length != left.length || other.length != right.length || n != first.n || m != second.n) return false;
        if (second.containsNullKey) {
            if (!Objects.equals(left[n], right[m])) return false;
            --remaining;
        }
        // Inspect the smaller table on cloned item tags; keep value equality in its original direction.
        if (n < m) {
            Object absent = second.defaultReturnValue();
            for (int i = n; remaining > 0 && i > 0; ) {
                Object key = own[--i];
                if (key == null) continue;
                --remaining;
                Object value = second.get(key);
                if (value == absent && !second.containsKey(key)) return false;
                if (!Objects.equals(left[i], value)) return false;
            }
            return remaining == 0;
        }
        Object absent = first.defaultReturnValue();
        for (int i = m; remaining > 0 && i > 0; ) {
            Object key = other[--i];
            if (key == null) continue;
            --remaining;
            Object oldValue;
            if (key == own[i]) {
                oldValue = left[i];
            } else {
                oldValue = first.get(key);
                if (oldValue == absent && !first.containsKey(key)) return false;
            }
            if (!Objects.equals(oldValue, right[i])) return false;
        }
        return remaining == 0;
    }
}
