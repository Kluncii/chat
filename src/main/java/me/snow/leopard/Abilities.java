package me.snow.leopard;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class Abilities implements Listener {
    private final SnowLeopardPlugin plugin;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> frozenPlayers = new HashMap<>();
    private final Set<Mob> frozenMobs = new HashSet<>();
    /** Игроки, для которых сейчас идёт цепное разрушение блоков. */
    private final Set<UUID> breaking = new HashSet<>();

    Abilities(SnowLeopardPlugin plugin) { this.plugin = plugin; }

    void shutdown() {
        frozenMobs.forEach(m -> m.setAI(true));
        frozenMobs.clear();
    }

    private boolean ready(Player p, CustomItem item, double seconds) {
        String key = p.getUniqueId() + item.id;
        long now = System.currentTimeMillis(), until = cooldowns.getOrDefault(key, 0L);
        if (now < until) {
            plugin.lang.actionBar(p, "cooldown", "seconds", (until - now) / 1000 + 1);
            return false;
        }
        cooldowns.put(key, now + (long) (seconds * 1000));
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (plugin.internalDamage || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (CustomItem.of(plugin, p.getInventory().getItemInMainHand()) != CustomItem.SNOW_SWORD) return;
        var cfg = plugin.getConfig();
        if (!ready(p, CustomItem.SNOW_SWORD, cfg.getDouble("items.snow_sword.cooldown-seconds", 10))) return;
        freeze(victim, (int) (cfg.getDouble("items.snow_sword.freeze-seconds", 2.5) * 20));
    }

    private void freeze(LivingEntity victim, int ticks) {
        victim.setFreezeTicks(victim.getMaxFreezeTicks() + ticks);
        victim.getWorld().spawnParticle(Particle.SNOWFLAKE, victim.getLocation().add(0, 1, 0), 50, 0.4, 0.8, 0.4, 0.02);
        victim.getWorld().playSound(victim.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 1.5f);
        LeopardBoss boss = plugin.bosses.get(victim);
        if (boss != null) {
            boss.freeze(ticks / 2);   // босс сопротивляется холоду
        } else if (victim instanceof Player p) {
            long until = System.currentTimeMillis() + ticks * 50L;
            frozenPlayers.put(p.getUniqueId(), until);
            plugin.lang.actionBar(p, "frozen");
        } else if (victim instanceof Mob mob && mob.hasAI()) {
            mob.setAI(false);
            frozenMobs.add(mob);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (frozenMobs.remove(mob)) mob.setAI(true);
            }, ticks);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Long until = frozenPlayers.get(e.getPlayer().getUniqueId());
        if (until == null) return;
        if (System.currentTimeMillis() > until) { frozenPlayers.remove(e.getPlayer().getUniqueId()); return; }
        Location from = e.getFrom(), to = e.getTo().clone();
        to.setX(from.getX());
        to.setZ(from.getZ());
        to.setY(Math.min(from.getY(), to.getY()));  // падать можно, прыгать нельзя
        e.setTo(to);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.useItemInHand() == Event.Result.DENY) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        CustomItem item = CustomItem.of(plugin, e.getItem());
        Player p = e.getPlayer();
        if (item == CustomItem.COLD_SHARD) {
            if (p.getFireTicks() <= 0 && !p.isInLava()) return;
            e.setCancelled(true);
            e.getItem().setAmount(e.getItem().getAmount() - 1);
            p.setFireTicks(0);
            p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 200, 0));
            p.playSound(p.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1f, 1f);
        } else if (item == CustomItem.BLIZZARD_STAFF) {
            e.setCancelled(true);
            if (!ready(p, item, plugin.getConfig().getDouble("items.blizzard_staff.cooldown-seconds", 8))) return;
            for (int i = -2; i <= 2; i++) {
                Snowball ball = p.launchProjectile(Snowball.class,
                        p.getLocation().getDirection().rotateAroundY(i * 0.1).multiply(1.6));
                ball.getPersistentDataContainer().set(plugin.snowKey, PersistentDataType.STRING, "staff");
            }
            p.playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 1f, 0.6f);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (breaking.contains(p.getUniqueId())) return;
        CustomItem item = CustomItem.of(plugin, p.getInventory().getItemInMainHand());
        List<Block> extra;
        if (item == CustomItem.ICE_PICKAXE && !p.isSneaking()) extra = square(p, e.getBlock());
        else if (item == CustomItem.FROST_AXE && Tag.LOGS.isTagged(e.getBlock().getType())) extra = tree(e.getBlock());
        else return;
        // следующий тик: сначала ломается исходный блок; breakBlock уважает приваты
        Bukkit.getScheduler().runTask(plugin, () -> {
            breaking.add(p.getUniqueId());
            try {
                for (Block b : extra) {
                    if (!p.isOnline() || CustomItem.of(plugin, p.getInventory().getItemInMainHand()) != item) break;
                    p.breakBlock(b);
                }
            } finally {
                breaking.remove(p.getUniqueId());
            }
        });
    }

    private List<Block> square(Player p, Block center) {
        List<Block> out = new ArrayList<>();
        BlockFace face = p.getTargetBlockFace(6);
        if (face == null || !Tag.MINEABLE_PICKAXE.isTagged(center.getType())) return out;
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 1; b++) {
                if (a == 0 && b == 0) continue;
                Block x = face.getModY() != 0 ? center.getRelative(a, 0, b)
                        : face.getModX() != 0 ? center.getRelative(0, a, b)
                        : center.getRelative(a, b, 0);
                if (Tag.MINEABLE_PICKAXE.isTagged(x.getType())) out.add(x);
            }
        return out;
    }

    private List<Block> tree(Block start) {
        int max = plugin.getConfig().getInt("items.frost_axe.max-logs", 64);
        List<Block> found = new ArrayList<>();
        Deque<Block> queue = new ArrayDeque<>(List.of(start));
        Set<Block> seen = new HashSet<>(queue);
        while (!queue.isEmpty() && found.size() < max) {
            Block b = queue.poll();
            if (!b.equals(start)) found.add(b);
            for (int x = -1; x <= 1; x++)
                for (int y = 0; y <= 1; y++)
                    for (int z = -1; z <= 1; z++) {
                        Block n = b.getRelative(x, y, z);
                        if (n.getType() == start.getType() && seen.add(n)) queue.add(n);
                    }
        }
        return found;
    }
}
