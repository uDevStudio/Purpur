package it.unimi.dsi.fastutil.objects;

import java.util.Objects;

/**
 * Called by NbtCompoundMapComparison only for exact Object2ObjectOpenHashMap maps.
 * Compare a fresh view each time. No cached references, hashes or decisions.
 */
public final class HwNbtEntries {
    private HwNbtEntries() {}

    public static boolean equal(Object2ObjectOpenHashMap<?, ?> a, Object2ObjectOpenHashMap<?, ?> b) {
        final int count = a.size;
        if (count != b.size || a.containsNullKey != b.containsNullKey) return false;
        if (count == 0) return true;
        final int n = a.n;
        if (n != b.n || a.containsNullKey) return other(a, b, count);
        final Object[] ak = a.key, bk = b.key, av = a.value, bv = b.value;
        final int len = n + 1;
        if (ak.length != len || bk.length != len || av.length != len || bv.length != len) return false;

        // A two-entry table often has occupied slots 3,0 in scan order.
        // Confirm both keys, both unused slots and the first value by identity.
        // No callback can run before comparing the last value normally.
        if (n == 4 && count == 2 && ak[3] != null && ak[3] == bk[3] && av[3] == bv[3]
                && ak[0] != null && ak[0] == bk[0]
                && ak[1] == null && bk[1] == null && ak[2] == null && bk[2] == null) {
            return Objects.equals(av[0], bv[0]);
        }
        // A one-entry table has a single ordered comparison.
        if (n == 2 && count == 1 && ak[1] == bk[1] && ak[0] == bk[0]) {
            if (ak[1] != null && ak[0] == null) return Objects.equals(av[1], bv[1]);
            if (ak[0] != null && ak[1] == null) return Objects.equals(av[0], bv[0]);
        }
        return paired(a, count, n, ak, bk, av, bv);
    }

    /** Scan the right table downwards, like the original, consulting the left table on mismatch. */
    private static boolean paired(Object2ObjectOpenHashMap<?, ?> a, int left, int end,
                                  Object[] ak, Object[] bk, Object[] av, Object[] bv) {
        final Object absent = a.defaultReturnValue();
        for (int i = end; i > 0 && left > 0; ) {
            Object key = bk[--i];
            if (key == null) continue;
            --left;
            Object old;
            if (key == ak[i]) old = av[i];
            else {
                old = a.get(key);
                if (old == absent && !a.containsKey(key)) return false;
            }
            if (!Objects.equals(old, bv[i])) return false;
        }
        return left == 0;
    }

    /** Different table capacities or a null key. Retain the null-key check and smaller table scan. */
    private static boolean other(Object2ObjectOpenHashMap<?, ?> a, Object2ObjectOpenHashMap<?, ?> b, int left) {
        final Object[] ak = a.key, bk = b.key, av = a.value, bv = b.value;
        final int na = av.length - 1, nb = bv.length - 1;
        if (ak.length != av.length || bk.length != bv.length || a.n != na || b.n != nb) return false;
        if (a.containsNullKey) {
            if (!Objects.equals(av[na], bv[nb])) return false;
            --left;
        }
        if (na >= nb) return paired(a, left, nb, ak, bk, av, bv);
        final Object absent = b.defaultReturnValue();
        for (int i = na; i > 0 && left > 0; ) {
            Object key = ak[--i];
            if (key == null) continue;
            --left;
            Object val = b.get(key);
            if (val == absent && !b.containsKey(key)) return false;
            if (!Objects.equals(av[i], val)) return false;
        }
        return left == 0;
    }
}
