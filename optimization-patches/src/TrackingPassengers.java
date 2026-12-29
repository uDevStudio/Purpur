package hw.purpur.patch;

import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import net.minecraft.server.v1_16_R3.Entity;
import net.minecraft.server.v1_16_R3.EntityItem;
import net.minecraft.server.v1_16_R3.EntityPlayer;

public final class TrackingPassengers {
    private TrackingPassengers() {}

    private static final int PASSENGERS = 1;
    private static final int ID = 2;
    private static final ClassValue<Integer> VANILLA_METHODS = new ClassValue<Integer>() {
        @Override
        protected Integer computeValue(Class<?> type) {
            try {
                int flags = type.getMethod("getAllPassengers").getDeclaringClass() == Entity.class ? PASSENGERS : 0;
                if (type.getMethod("getId").getDeclaringClass() == Entity.class) flags |= ID;
                return flags;
            } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
                return 0;
            }
        }
    };

    // Avoid ClassValue lookups for the most common exact types.
    private static final int DROPS = VANILLA_METHODS.get(EntityItem.class);
    private static final int PLAYERS = VANILLA_METHODS.get(EntityPlayer.class);

    private static int vanillaMethods(Class<?> type) {
        if (type == EntityItem.class) return DROPS;
        if (type == EntityPlayer.class) return PLAYERS;
        return VANILLA_METHODS.get(type);
    }

    public static Collection<Entity> forTracking(Entity entity) {
        if (entity.passengers.isEmpty() && (vanillaMethods(entity.getClass()) & PASSENGERS) != 0) {
            return Collections.emptySet();
        }
        return entity.getAllPassengers();
    }

    /**
     * The in-range branch in build 1171 only uses chunk readiness to insert new viewers.
     * An existing entry (including Boolean.FALSE after the first absolute move) cannot
     * be inserted again. The subsequent removeQueue cleanup invokes getId before
     * putIfAbsent, so retain the original path for any override with potential side effects.
     */
    public static boolean alreadyTracking(Entity entity, Map<?, ?> viewers, EntityPlayer viewer) {
        return !(entity instanceof EntityPlayer)
                && viewer.getClass() == EntityPlayer.class
                && (vanillaMethods(entity.getClass()) & ID) != 0
                && viewers.getClass() == Reference2BooleanOpenHashMap.class
                && ((Reference2BooleanOpenHashMap<?>) viewers).containsKey(viewer);
    }
}
