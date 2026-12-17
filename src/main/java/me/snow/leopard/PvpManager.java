package me.snow.leopard;

import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;

/** PvP-режим возле барса. Выход в этом режиме = все вещи на землю (без смерти, поэтому могилы не срабатывают). */
final class PvpManager implements Listener {
    private static final class Tag {
        long until, total;
        BossBar bar;
    }

    private final SnowLeopardPlugin plugin;
    private final Map<UUID, Tag> tags = new HashMap<>();

    PvpManager(SnowLeopardPlugin plugin) { this.plugin = plugin; }

    private long millis(String key, int fallback) {
        return plugin.getConfig().getInt("pvp." + key, fallback) * 1000L;
    }

    private static boolean playing(Player p) {
        return !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    private boolean tagged(Player p) {
        Tag t = tags.get(p.getUniqueId());
        return t != null && t.until > System.currentTimeMillis();
    }

    /** Гарантирует не меньше duration секунд и добавляет extra миллисекунд. */
    private void tag(Player p, long extra) {
        if (!plugin.getConfig().getBoolean("pvp.enabled", true) || !playing(p)) return;
        long now = System.currentTimeMillis();
        Tag t = tags.get(p.getUniqueId());
        boolean fresh = t == null;
        if (fresh) {
            t = new Tag();
            var color = plugin.lang.barColor("pvp.bar-color", BossBar.Color.RED);
            t.bar = BossBar.bossBar(plugin.lang.get("pvp.bar"), 1f, color, BossBar.Overlay.PROGRESS);
            tags.put(p.getUniqueId(), t);
        }
        t.until = Math.max(t.until, now + millis("duration-seconds", 30)) + extra;
        long max = millis("max-seconds", 300);
        if (max > 0) t.until = Math.min(t.until, now + max);
        t.total = Math.max(t.total, t.until - now);
        update(p, t, now);
        if (fresh) {
            p.showBossBar(t.bar);
            plugin.lang.send(p, "pvp.start");
        }
    }

    private void update(Player p, Tag t, long now) {
        long left = Math.max(0, t.until - now);
        t.bar.name(plugin.lang.get("pvp.bar", "time", (left + 999) / 1000));
        t.bar.progress(Math.max(0f, Math.min(1f, (float) left / Math.max(1, t.total))));
    }

    /** Вызывается раз в полсекунды. */
    void tick(Collection<LeopardBoss> bosses) {
        double radius = plugin.getConfig().getDouble("pvp.radius", 30);
        for (LeopardBoss boss : bosses) {
            if (!boss.alive()) continue;
            Location at = boss.wolf.getLocation();
            for (Player p : at.getWorld().getPlayers())
                if (p.getLocation().distanceSquared(at) <= radius * radius) tag(p, 0);
        }
        long now = System.currentTimeMillis();
        for (var it = tags.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Player p = Bukkit.getPlayer(entry.getKey());
            Tag t = entry.getValue();
            if (p == null) { it.remove(); continue; }
            if (t.until <= now) {
                p.hideBossBar(t.bar);
                plugin.lang.send(p, "pvp.end");
                it.remove();
            } else {
                update(p, t, now);
            }
        }
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p;
        return null;
    }

    /** Разрешает удары между двумя игроками в PvP-режиме, даже если их отменил приват. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onForcePvp(EntityDamageByEntityEvent e) {
        if (!e.isCancelled() || !plugin.getConfig().getBoolean("pvp.force-pvp", true)) return;
        Player a = attacker(e.getDamager());
        if (a != null && e.getEntity() instanceof Player v && a != v && tagged(a) && tagged(v)) e.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim) || e.getDamage() <= 0 || !tagged(victim)) return;
        Player a = attacker(e.getDamager());
        if (a == null || a == victim) return;
        long add = millis("hit-add-seconds", 30);
        tag(victim, add);
        plugin.lang.actionBar(victim, "pvp.hit", "player", a.getName(), "seconds", add / 1000);
        if (plugin.getConfig().getBoolean("pvp.tag-attacker", true) && !tagged(a)) tag(a, 0);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) { clear(e.getEntity()); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        boolean wasTagged = tagged(p);
        clear(p);
        if (!wasTagged || p.isDead()) return;
        var cfg = plugin.getConfig();
        boolean punish = switch (e.getReason()) {
            case DISCONNECTED -> cfg.getBoolean("pvp.drop-on-quit", true);
            case TIMED_OUT -> cfg.getBoolean("pvp.drop-on-timeout", true);
            default -> cfg.getBoolean("pvp.drop-on-kick", false);
        };
        if (!punish) return;
        dropEverything(p);
        plugin.lang.broadcast("pvp.logout", "player", p.getName());
    }

    private void dropEverything(Player p) {
        Location at = p.getLocation();
        var inv = p.getInventory();
        for (ItemStack s : inv.getContents()) drop(at, s);   // инвентарь, броня, вторая рука
        inv.clear();
        drop(at, p.getItemOnCursor());
        p.setItemOnCursor(null);
        if (p.getOpenInventory().getTopInventory() instanceof CraftingInventory grid) {
            ItemStack[] matrix = grid.getMatrix();
            for (ItemStack s : matrix) drop(at, s);
            grid.setMatrix(new ItemStack[matrix.length]);
        }
        if (plugin.getConfig().getBoolean("pvp.drop-exp", false)) {
            int exp = p.calculateTotalExperiencePoints();
            if (exp > 0) at.getWorld().spawn(at, ExperienceOrb.class, o -> o.setExperience(exp));
            p.setTotalExperience(0);
            p.setLevel(0);
            p.setExp(0);
        }
    }

    private static void drop(Location at, ItemStack s) {
        if (s == null || s.getType().isAir() || s.containsEnchantment(Enchantment.VANISHING_CURSE)) return;
        at.getWorld().dropItemNaturally(at, s.clone());
    }

    private void clear(Player p) {
        Tag t = tags.remove(p.getUniqueId());
        if (t != null) p.hideBossBar(t.bar);
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) clear(p);
        tags.clear();
    }
}
