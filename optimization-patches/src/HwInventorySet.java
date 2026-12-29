package net.minecraft.server.v1_16_R3;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Predicate;

/**
 * An ordinary HashSet with a lazily built candidate index. This index stores no
 * player state, item stack or predicate result. Only the server's JSON parser
 * marks privately created single-item arrays, never the public varargs factory.
 */
final class HwInventorySet<E> extends HashSet<E> {
    private static final long serialVersionUID = 1L;
    private static final Object GENERAL = new Object();
    private static final VarHandle ITEM, TAG, KEY;
    static {
        VarHandle item = null, tag = null, key = null;
        try {
            Class<?> type = CriterionConditionItem.class;
            var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
            item = lookup.findVarHandle(type, "c", Item.class);
            tag = lookup.findVarHandle(type, "b", Tag.class);
            var ruleType = CriterionTriggerInventoryChanged.a.class;
            key = MethodHandles.privateLookupIn(ruleType, MethodHandles.lookup()).findVarHandle(ruleType, "hwParsedKey", Object.class);
        } catch (ReflectiveOperationException | SecurityException unavailable) {
            key = null;
        }
        ITEM = item;
        TAG = tag;
        KEY = key;
    }

    /** Called with an unpublished instance and the unaliased contents of its private array. */
    static void parsed(CriterionTriggerInventoryChanged.a rule, CriterionConditionItem[] items) {
        if (KEY == null || rule.b() != CriterionConditionEntity.b.a || items == null) return;
        for (CriterionConditionItem condition : items) {
            if (condition == null || condition.getClass() != CriterionConditionItem.class) return;
            Object tag = TAG.get(condition);
            if (tag != null && tag.getClass() != TagSet.class) return;
        }
        Object key = GENERAL;
        if (items.length == 1 && items[0] != CriterionConditionItem.a && TAG.get(items[0]) == null) {
            Item concrete = (Item) ITEM.get(items[0]);
            if (concrete != null) key = concrete;
        }
        KEY.set(rule, key);
    }

    static HashSet<?> create(CriterionTriggerAbstract<?> trigger) {
        return KEY != null && trigger != null && trigger.getClass() == CriterionTriggerInventoryChanged.class
                ? new HwInventorySet<>() : new HashSet<>();
    }

    /** This changes neither the predicate nor the tick's inventory/slot counts. */
    private static final class Scan implements Predicate<Object> {
        final Predicate<Object> original;
        final ItemStack stack;
        Scan(Predicate<Object> original, ItemStack stack) {
            this.original = original;
            this.stack = stack;
        }
        @Override public boolean test(Object rule) { return original.test(rule); }
    }

    static Predicate<Object> scan(Predicate<Object> test, CriterionTriggerInventoryChanged trigger,
                                  EntityPlayer player, PlayerInventory inventory, ItemStack changed) {
        if (KEY == null || trigger.getClass() != CriterionTriggerInventoryChanged.class ||
            player == null || player.getClass() != EntityPlayer.class || changed == null ||
            inventory == null || inventory.getClass() != PlayerInventory.class || player.inventory != inventory)
            return test;
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || !server.isMainThread()) return test;
        return new Scan(test, changed);
    }

    static Iterator<?> select(Set<?> set, Predicate<?> test) {
        if (test instanceof Scan scan && set instanceof HwInventorySet<?> own) {
            return own.candidates(scan.stack);
        }
        return set.iterator();
    }

    private transient volatile Index index;
    private transient Thread owner = Thread.currentThread();
    private transient volatile boolean foreign;
    private transient int unchanged;

    private void resetIndex() {
        if (owner != Thread.currentThread()) foreign = true;
        index = null;
        unchanged = 0;
    }

    @Override public boolean add(E value) {
        if (!super.add(value)) return false;
        resetIndex();
        return true;
    }

    @Override public boolean remove(Object value) {
        if (!super.remove(value)) return false;
        resetIndex();
        return true;
    }

    @Override public void clear() {
        try { super.clear(); }
        finally { resetIndex(); }
    }

    @Override public Iterator<E> iterator() {
        Iterator<E> source = super.iterator();
        return new Iterator<E>() {
            @Override public boolean hasNext() { return source.hasNext(); }
            @Override public E next() { return source.next(); }
            @Override public void remove() {
                source.remove();
                resetIndex();
            }
        };
    }

    @Override public Object clone() {
        var result = (HwInventorySet<?>) super.clone();
        result.index = null;
        result.unchanged = 0;
        result.owner = Thread.currentThread();
        return result;
    }

    private static final class Index {
        final Object[] entries;
        final int[] next;
        final Reference2IntOpenHashMap<Item> head;
        int general;

        Index(Object[] entries) {
            this.entries = entries;
            this.next = new int[entries.length];
            this.head = new Reference2IntOpenHashMap<>(Math.min(384, entries.length));
            this.head.defaultReturnValue(entries.length);
            this.general = entries.length;
        }
    }

    private Index build() {
        // Use the HashSet iterator itself for the original grant and veto order.
        Object[] entries = new Object[size()];
        int count = 0;
        for (Iterator<E> it = super.iterator(); it.hasNext();) entries[count++] = it.next();
        if (count != entries.length) return null;
        Index result = new Index(entries);
        for (int i = count - 1; i >= 0; --i) {
            Object value = entries[i];
            if (value == null || value.getClass() != CriterionTrigger.a.class) return null;
            CriterionInstance instance = ((CriterionTrigger.a<?>) value).a();
            if (instance == null || instance.getClass() != CriterionTriggerInventoryChanged.a.class) return null;
            Object key = KEY.get((CriterionTriggerInventoryChanged.a) instance);
            if (key == GENERAL) {
                result.next[i] = result.general;
                result.general = i;
            } else if (key instanceof Item item) {
                result.next[i] = result.head.put(item, i);
            } else {
                return null;
            }
        }
        return result;
    }

    /** Consumers never remove through this private iteration path. */
    Iterator<?> candidates(ItemStack stack) {
        if (KEY == null || size() < 96 || size() > 8192 || owner != Thread.currentThread() || foreign)
            return super.iterator();
        Index current = index;
        if (current == null) {
            // Do not repeatedly build while joining, granting many recipes, or
            // processing an unsupported set. A mutation resets both fields.
            if (unchanged < 3) { ++unchanged; return super.iterator(); }
            if (unchanged > 3) return super.iterator();
            ++unchanged;
            current = build();
            if (current == null || foreign) return super.iterator();
            index = current;
        }
        return new Matches(current, stack);
    }

    private final class Matches implements Iterator<Object> {
        private final Index snapshot;
        private final ItemStack changed;
        private final Item original;
        private int exact, general, after;
        private boolean remainder;

        Matches(Index snapshot, ItemStack changed) {
            this.snapshot = snapshot;
            this.changed = changed;
            this.original = changed.getItem();
            this.exact = snapshot.head.getInt(original);
            this.general = snapshot.general;
        }

        @Override public boolean hasNext() {
            if (after == snapshot.entries.length) return false;
            if (index != snapshot) throw new ConcurrentModificationException();
            // An unusual condition that changes the item being evaluated cannot
            // invalidate an earlier negative. Revert to scanning all later entries.
            if (changed.getItem() != original) remainder = true;
            return (remainder ? after : Math.min(exact, general)) < snapshot.entries.length;
        }

        @Override public Object next() {
            if (!hasNext()) throw new NoSuchElementException();
            if (remainder) return snapshot.entries[after++];
            int at;
            if (exact < general) {
                at = exact;
                exact = snapshot.next[exact];
            } else {
                at = general;
                general = snapshot.next[general];
            }
            after = at + 1;
            return snapshot.entries[at];
        }
    }
}
