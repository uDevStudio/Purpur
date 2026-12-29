package net.minecraft.server.v1_16_R3;

import java.util.EnumMap;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.craftbukkit.v1_16_R3.inventory.CraftItemStack;

/** Avoid a lookup only when the exact, live map is empty and no custom item is involved. */
public final class HwHotOps {
    private HwHotOps() {}
    public static int despawn(EntityItem drop) {
        ItemStack stack = drop.getItemStack();
        org.bukkit.inventory.ItemStack mirror = stack.getBukkitStack();
        if (drop.getClass() == EntityItem.class && stack.getClass() == ItemStack.class && mirror.getClass() == CraftItemStack.class) {
            Map<Material,Integer> rates = drop.world.paperConfig.altItemDespawnRateMap;
            if (rates != null && rates.getClass() == EnumMap.class && rates.isEmpty()) {
                Item item = stack.getItem();
                Class<?> c = item == null ? null : item.getClass();
                // Exact classes use identity hashing. Preserve callbacks on all other types.
                if (c == Item.class || c == ItemBlock.class || c == ItemSword.class || c == ItemArmor.class)
                    return drop.world.spigotConfig.itemDespawnRate;
            }
        }
        Material type = mirror.getType();
        return drop.world.paperConfig.altItemDespawnRateMap.getOrDefault(type, drop.world.spigotConfig.itemDespawnRate);
    }
}
