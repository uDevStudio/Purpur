package net.minecraft.server.v1_16_R3;

import com.google.gson.JsonParser;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Drive the real inventory trigger on detached objects, without starting a server. */
@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class InventoryCallbacks {
    private static final PrintStream LOG = System.out;
    private static final int SIZE = 128;
    private static sun.misc.Unsafe unsafe;
    private static EntityPlayer player;
    private static Recorder recorder;
    private static CriterionTriggerInventoryChanged trigger;
    private static Advancement advancement;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static <T> T detached(Class<T> type) throws InstantiationException {
        return type.cast(unsafe.allocateInstance(type));
    }

    private static final class Recorder extends AdvancementDataPlayer {
        List<String> granted;
        Runnable onGrant;
        private Recorder() { super(null, null, null, null, null); }
        @Override public boolean grantCriteria(Advancement a, String key) {
            granted.add(key);
            if (onGrant != null) {
                Runnable action = onGrant;
                onGrant = null;
                action.run();
            }
            return true;
        }
    }

    private static final class CallbackTag extends NBTTagCompound {
        int calls, at;
        Runnable action;
        @Override public int getInt(String key) {
            if ("Damage".equals(key) && ++calls == at) action.run();
            return super.getInt(key);
        }
    }

    private static void setup() throws Exception {
        DispenserRegistry.init();
        unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        DedicatedServer server = detached(DedicatedServer.class);
        field(MinecraftServer.class, "SERVER").set(null, server);
        field(MinecraftServer.class, "serverThread").set(server, Thread.currentThread());
        server.dataPackResources = detached(DataPackResources.class);
        field(DataPackResources.class, "f").set(server.dataPackResources, detached(LootPredicateManager.class));
        field(DataPackResources.class, "g").set(server.dataPackResources, detached(LootTableRegistry.class));
        WorldServer world = detached(WorldServer.class);
        field(WorldServer.class, "server").set(world, server);
        player = detached(EntityPlayer.class);
        player.world = world;
        field(Entity.class, "loc").set(player, new Vec3D(0, 0, 0));
        field(EntityPlayer.class, "server").set(player, server);
        field(EntityHuman.class, "inventory").set(player, new PlayerInventory(player));
        recorder = detached(Recorder.class);
        field(AdvancementDataPlayer.class, "criterionData").set(recorder, new IdentityHashMap<>());
        field(EntityPlayer.class, "advancementDataPlayer").set(player, recorder);
        recorder.granted = new ArrayList<>();
        trigger = CriterionTriggers.e;
        advancement = new Advancement(new MinecraftKey("test", "inventory"), null, null,
                AdvancementRewards.a, Map.of(), new String[0][]);
    }

    private static CriterionTrigger.a listener(String label, boolean iron) {
        String item = iron ? "iron_ingot" : "diamond";
        var json = new JsonParser().parse("{\"items\":[{\"item\":\"minecraft:" + item + "\"}]}");
        return new CriterionTrigger.a<>(trigger.a(json.getAsJsonObject(), (LootDeserializationContext) null),
                advancement, label);
    }

    private enum Action { REMOVE, ADD, CHANGE_ITEM, REENTER }

    private record Result(boolean failedFast, int reads, List<String> grants) {}

    private static Result scan(Set<CriterionTrigger.a> set, int at, Action kind) {
        recorder.criterionData.put(trigger, set);
        recorder.granted.clear();
        recorder.onGrant = null;
        ItemStack stack = new ItemStack(Items.IRON_INGOT);
        CallbackTag tag = new CallbackTag();
        stack.tag = tag;
        player.inventory.setItem(0, stack);
        var first = set.iterator().next();
        tag.at = at;
        tag.action = switch (kind) {
            case REMOVE -> () -> trigger.b(recorder, first);
            case ADD -> () -> trigger.a(recorder, listener("new", true));
            case CHANGE_ITEM -> () -> stack.setItem(Items.DIAMOND);
            case REENTER -> () -> recorder.onGrant = () -> {
                trigger.b(recorder, first);
                trigger.a(player, player.inventory, stack);
            };
        };
        boolean failedFast = false;
        try {
            trigger.a(player, player.inventory, stack);
        } catch (ConcurrentModificationException failure) {
            failedFast = true;
        }
        return new Result(failedFast, tag.calls, List.copyOf(recorder.granted));
    }

    private static void compare(int at, Action kind) throws Exception {
        recorder.criterionData.clear();
        Set<CriterionTrigger.a> full = new HashSet<>();
        Map<CriterionTrigger.a, String> labels = new IdentityHashMap<>();
        for (int i = 0; i < SIZE; ++i) {
            String name = "r" + i;
            var listener = listener(name, kind != Action.CHANGE_ITEM || i % 2 == 0);
            trigger.a(recorder, listener);
            labels.put(listener, name);
            full.add(listener);
        }
        var actual = recorder.criterionData.get(trigger);
        if (!new ArrayList<>(full).equals(new ArrayList<>(actual))) throw new AssertionError("initial order");
        for (int i = 0; i < 5; ++i) trigger.a(player, player.inventory, ItemStack.b);
        if (field(actual.getClass(), "index").get(actual) == null) throw new AssertionError("index inactive");
        List<String> order = full.stream().map(labels::get).toList();
        Result expected = scan(full, at, kind);
        Result got = scan(actual, at, kind);
        if (!expected.equals(got)) throw new AssertionError(kind + " #" + at + " " + expected + " vs " + got);
        if (kind == Action.REMOVE || kind == Action.ADD) {
            // HashSet.hasNext() can return false after the final element even if the set changed.
            Result exact = new Result(at < SIZE, at, at < SIZE ? List.of() : order);
            if (!got.equals(exact)) throw new AssertionError("incorrect mutation outcome " + got);
        } else if (got.failedFast || got.reads < at || (kind == Action.REENTER && got.grants.size() != 2 * SIZE - 1)) {
            throw new AssertionError("callback did not run " + got);
        }
    }

    public static void main(String[] args) {
        try {
            setup();
            for (Action kind : new Action[]{Action.REMOVE, Action.ADD}) {
                compare(SIZE - 1, kind);
                compare(SIZE, kind);
            }
            compare(2, Action.CHANGE_ITEM);
            compare(1, Action.REENTER);
            LOG.println("INVENTORY_CALLBACKS PASS cases=6");
        } catch (Throwable failure) {
            failure.printStackTrace(LOG);
            System.exit(1);
        }
    }
}
