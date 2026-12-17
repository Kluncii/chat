package me.snow.leopard;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.*;

final class Shop implements Listener {
    private static final int[] GRID = {10, 11, 12, 19, 20, 21, 28, 29, 30};
    private static final int RESULT = 24, CRAFT = 40, BACK = 36;
    private final SnowLeopardPlugin plugin;

    /** view == null - каталог, иначе рецепт предмета. */
    private static final class Menu implements InventoryHolder {
        final CustomItem view;
        Inventory inventory;
        Menu(CustomItem view) { this.view = view; }
        @Override public Inventory getInventory() { return inventory; }
    }

    Shop(SnowLeopardPlugin plugin) { this.plugin = plugin; }

    private static List<CustomItem> craftable() {
        return List.of(CustomItem.SNOW_SWORD, CustomItem.ICE_PICKAXE, CustomItem.FROST_AXE, CustomItem.BLIZZARD_STAFF);
    }

    private int cost(CustomItem item, String what) {
        return Math.max(1, plugin.getConfig().getInt("items." + item.id + "." + what, what.equals("shards") ? 2 : 1));
    }

    void registerRecipes() {
        for (CustomItem item : craftable()) {
            NamespacedKey key = new NamespacedKey(plugin, item.id);
            Bukkit.removeRecipe(key);
            int shards = cost(item, "shards"), sticks = cost(item, "sticks");
            if (shards + sticks > 9) continue;   // только через /bossshop
            ShapelessRecipe recipe = new ShapelessRecipe(key, item.create(plugin));
            for (int i = 0; i < shards; i++)
                recipe.addIngredient(new RecipeChoice.ExactChoice(CustomItem.COLD_SHARD.create(plugin)));
            for (int i = 0; i < sticks; i++) recipe.addIngredient(Material.STICK);
            Bukkit.addRecipe(recipe);
        }
    }

    private boolean foreign(Recipe recipe, ItemStack[] matrix) {
        if (recipe instanceof Keyed k && k.getKey().getNamespace().equals(plugin.itemKey.getNamespace())) return false;
        // починку двух одинаковых инструментов тоже запрещаем: она стирает способность
        for (ItemStack s : matrix) if (CustomItem.of(plugin, s) != null) return true;
        return false;
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        if (foreign(e.getRecipe(), e.getInventory().getMatrix())) e.getInventory().setResult(null);
    }

    @EventHandler
    public void onCrafter(CrafterCraftEvent e) {
        if (e.getBlock().getState() instanceof org.bukkit.block.Crafter crafter
                && foreign(e.getRecipe(), crafter.getInventory().getContents())) e.setCancelled(true);
    }

    private Menu menu(CustomItem view, int size, Component title) {
        Menu menu = new Menu(view);
        menu.inventory = Bukkit.createInventory(menu, size, title);
        return menu;
    }

    private ItemStack button(Material type, Component name) {
        ItemStack stack = new ItemStack(type);
        var meta = stack.getItemMeta();
        meta.displayName(name);
        stack.setItemMeta(meta);
        return stack;
    }

    void open(Player p) {
        Menu menu = menu(null, 27, plugin.lang.get("shop.title"));
        int slot = 10;
        for (CustomItem item : craftable()) {
            ItemStack icon = item.create(plugin);
            var meta = icon.getItemMeta();
            List<Component> lore = new ArrayList<>(meta.lore());
            lore.add(plugin.lang.get("shop.cost", "shards", cost(item, "shards"), "sticks", cost(item, "sticks")));
            lore.add(plugin.lang.get("shop.click"));
            meta.lore(lore);
            icon.setItemMeta(meta);
            menu.inventory.setItem(slot, icon);
            slot += 2;
        }
        p.openInventory(menu.inventory);
    }

    private void openRecipe(Player p, CustomItem item) {
        Menu menu = menu(item, 45, plugin.lang.get("items." + item.id + ".name"));
        ItemStack filler = button(Material.LIGHT_BLUE_STAINED_GLASS_PANE, Component.text(" "));
        for (int i = 0; i < 45; i++) menu.inventory.setItem(i, filler);
        int shards = cost(item, "shards"), sticks = cost(item, "sticks");
        for (int i = 0; i < 9; i++) {
            ItemStack s = i < shards ? CustomItem.COLD_SHARD.create(plugin)
                    : i < shards + sticks ? new ItemStack(Material.STICK) : null;
            menu.inventory.setItem(GRID[i], s);
        }
        menu.inventory.setItem(RESULT, item.create(plugin));
        menu.inventory.setItem(CRAFT, button(Material.LIME_CONCRETE, plugin.lang.get("shop.create")));
        menu.inventory.setItem(BACK, button(Material.ARROW, plugin.lang.get("shop.back")));
        p.openInventory(menu.inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != menu.inventory) return;
        int slot = e.getSlot();
        // открывать/менять инвентарь безопаснее в следующем тике
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.getOpenInventory().getTopInventory().getHolder() != menu) return;
            if (menu.view == null) {
                int index = (slot - 10) / 2;
                if (slot >= 10 && (slot - 10) % 2 == 0 && index < craftable().size()) openRecipe(p, craftable().get(index));
            } else if (slot == BACK) {
                open(p);
            } else if (slot == CRAFT) {
                craft(p, menu.view);
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private boolean matches(ItemStack s, boolean shard) {
        if (s == null) return false;
        CustomItem custom = CustomItem.of(plugin, s);
        return shard ? custom == CustomItem.COLD_SHARD : custom == null && s.getType() == Material.STICK;
    }

    private void craft(Player p, CustomItem item) {
        int shards = cost(item, "shards"), sticks = cost(item, "sticks");
        int haveShards = 0, haveSticks = 0;
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (ItemStack s : contents) {
            if (matches(s, true)) haveShards += s.getAmount();
            if (matches(s, false)) haveSticks += s.getAmount();
        }
        if (haveShards < shards || haveSticks < sticks) {
            plugin.lang.send(p, "shop.missing", "have_shards", haveShards, "shards", shards,
                    "have_sticks", haveSticks, "sticks", sticks);
            return;
        }
        for (ItemStack s : contents) {
            boolean shard = matches(s, true);
            if (!shard && !matches(s, false)) continue;
            int take = Math.min(s.getAmount(), shard ? shards : sticks);
            s.setAmount(s.getAmount() - take);
            if (shard) shards -= take; else sticks -= take;
        }
        p.getInventory().setStorageContents(contents);
        p.getInventory().addItem(item.create(plugin)).values()
                .forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.7f, 1.4f);
    }

    void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
    }
}
