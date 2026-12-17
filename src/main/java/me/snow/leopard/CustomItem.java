package me.snow.leopard;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

enum CustomItem {
    COLD_SHARD("cold_shard", Material.ECHO_SHARD),
    SNOW_SWORD("snow_sword", Material.DIAMOND_SWORD),
    ICE_PICKAXE("ice_pickaxe", Material.DIAMOND_PICKAXE),
    FROST_AXE("frost_axe", Material.DIAMOND_AXE),
    BLIZZARD_STAFF("blizzard_staff", Material.BLAZE_ROD);

    final String id;
    final Material material;

    CustomItem(String id, Material material) {
        this.id = id; this.material = material;
    }

    static CustomItem byId(String id) {
        for (CustomItem c : values()) if (c.id.equalsIgnoreCase(id)) return c;
        return null;
    }

    static CustomItem of(SnowLeopardPlugin plugin, ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        String id = stack.getItemMeta().getPersistentDataContainer().get(plugin.itemKey, PersistentDataType.STRING);
        return id == null ? null : byId(id);
    }

    ItemStack create(SnowLeopardPlugin plugin) {
        ItemStack stack = new ItemStack(material);
        var meta = stack.getItemMeta();
        meta.displayName(plugin.lang.get("items." + id + ".name"));
        meta.lore(plugin.lang.list("items." + id + ".lore").stream().map(line -> Lang.parse(line)).toList());
        meta.setItemModel(new NamespacedKey("snowleopard", id));
        meta.getPersistentDataContainer().set(plugin.itemKey, PersistentDataType.STRING, id);
        stack.setItemMeta(meta);
        return stack;
    }
}
