package me.snow.leopard;

import java.util.HexFormat;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class SnowLeopardPlugin extends JavaPlugin implements Listener {
    NamespacedKey itemKey, snowKey, bossKey;
    BossManager bosses;
    Abilities abilities;
    Shop shop;
    Lang lang;
    PvpManager pvp;
    BlockRestorer blocks;
    /** true, пока урон наносит сам плагин (чтобы не срабатывали укус и способности). */
    boolean internalDamage;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "item");
        snowKey = new NamespacedKey(this, "snow");
        bossKey = new NamespacedKey(this, "boss");
        lang = new Lang(this);
        pvp = new PvpManager(this);
        blocks = new BlockRestorer(this);
        blocks.recover();
        bosses = new BossManager(this);
        abilities = new Abilities(this);
        shop = new Shop(this);
        for (var l : new Listener[]{this, bosses, abilities, shop, pvp, blocks}) getServer().getPluginManager().registerEvents(l, this);
        shop.registerRecipes();
        getServer().getScheduler().runTaskTimer(this, bosses::tick, 1L, 1L);
    }

    @Override
    public void onDisable() {
        if (abilities != null) abilities.shutdown();
        if (bosses != null) bosses.removeAll();
        if (pvp != null) pvp.shutdown();
        if (shop != null) shop.closeAll();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        String url = getConfig().getString("resource-pack.url", "");
        if (url.isBlank()) return;
        String sha = getConfig().getString("resource-pack.sha1", "");
        byte[] hash = sha.length() == 40 ? HexFormat.of().parseHex(sha) : null;
        e.getPlayer().setResourcePack(url, hash, lang.get("resource-pack"),
                getConfig().getBoolean("resource-pack.required", true));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("bossshop")) {
            if (sender instanceof Player p) shop.open(p);
            return true;
        }
        if (args.length == 0) return false;
        String sub = args[0].toLowerCase();
        if (sub.equals("reload")) {
            reloadConfig();
            shop.closeAll();
            shop.registerRecipes();
            lang.send(sender, "command.reload");
            return true;
        }
        if (sub.equals("remove")) {
            bosses.removeAll();
            lang.send(sender, "command.removed");
            return true;
        }
        if (sub.equals("mode")) {
            String mode = args.length > 1 ? args[1].toLowerCase() : "";
            if (!mode.equals("random") && !mode.equals("fixed") && !mode.equals("player")) return false;
            getConfig().set("spawn.mode", mode);
            saveConfig();
            lang.send(sender, "command.mode", "mode", mode);
            return true;
        }
        if (sub.equals("spawn") && args.length == 2) {
            switch (args[1].toLowerCase()) {
                case "random" -> bosses.spawnRandom();
                case "point" -> bosses.spawnFixed();
                case "auto" -> bosses.spawnByMode();
                default -> { return false; }
            }
            lang.send(sender, "command.spawning");
            return true;
        }
        if (sub.equals("spawn") || sub.equals("setspawn")) {
            Location at;
            if (args.length == 1) {
                if (!(sender instanceof Player p)) {
                    lang.send(sender, "command.players-only");
                    return true;
                }
                at = p.getLocation();
            } else {
                at = parse(sender, args);
                if (at == null) {
                    lang.send(sender, "command.bad-coords");
                    return true;
                }
            }
            if (sub.equals("spawn")) {
                bosses.spawn(at);
                return true;
            }
            getConfig().set("spawn.mode", "fixed");
            getConfig().set("spawn.world", at.getWorld().getName());
            getConfig().set("spawn.x", at.getX());
            getConfig().set("spawn.y", at.getY());
            getConfig().set("spawn.z", at.getZ());
            saveConfig();
            lang.send(sender, "command.spawn-saved", "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(),
                    "world", at.getWorld().getName());
            return true;
        }
        if (!(sender instanceof Player p)) {
            lang.send(sender, "command.players-only");
            return true;
        }
        switch (sub) {
            case "give" -> {
                CustomItem item = args.length > 1 ? CustomItem.byId(args[1]) : null;
                if (item == null) {
                    lang.send(p, "command.items");
                    return true;
                }
                int amount = 1;
                if (args.length > 2) {
                    try { amount = Math.max(1, Math.min(64, Integer.parseInt(args[2]))); }
                    catch (NumberFormatException ignored) { }
                }
                for (int i = 0; i < amount; i++) p.getInventory().addItem(item.create(this));
            }
            default -> { return false; }
        }
        return true;
    }

    /** <x> <y> <z> [мир]; без мира берётся мир игрока или spawn.world. */
    private Location parse(CommandSender sender, String[] args) {
        if (args.length < 4 || args.length > 5) return null;
        World world = args.length == 5 ? Bukkit.getWorld(args[4])
                : sender instanceof Player p ? p.getWorld()
                : Bukkit.getWorld(getConfig().getString("spawn.world", "world"));
        if (world == null) return null;
        try {
            double x = Double.parseDouble(args[1]), y = Double.parseDouble(args[2]), z = Double.parseDouble(args[3]);
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return null;
            return new Location(world, x, y, z);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
