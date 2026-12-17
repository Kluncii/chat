package me.snow.leopard;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

final class BossManager implements Listener {
    private final SnowLeopardPlugin plugin;
    private final Map<UUID, LeopardBoss> bosses = new HashMap<>();
    private final Map<UUID, BukkitTask> vampirism = new HashMap<>();
    private String lastFired = "";
    private int ticks;
    private boolean searching;
    private int generation;

    BossManager(SnowLeopardPlugin plugin) { this.plugin = plugin; }

    LeopardBoss get(Entity e) { return bosses.get(e.getUniqueId()); }

    void spawn(Location at) {
        LeopardBoss boss = new LeopardBoss(plugin, at);
        bosses.put(boss.wolf.getUniqueId(), boss);
        plugin.lang.broadcast("spawn", "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(),
                "world", at.getWorld().getName());
    }

    void removeAll() {
        generation++;       // отменяет незаконченный поиск случайной точки
        searching = false;
        bosses.values().forEach(LeopardBoss::remove);
        bosses.clear();
        vampirism.values().forEach(BukkitTask::cancel);
        vampirism.clear();
        plugin.blocks.restoreAll();
    }

    void tick() {
        int despawn = plugin.getConfig().getInt("spawn.despawn-minutes", 30) * 1200;
        bosses.entrySet().removeIf(entry -> {
            LeopardBoss b = entry.getValue();
            boolean expired = despawn > 0 && b.alive() && b.age() > despawn;
            if (expired) b.remove();
            if (!expired && b.tick()) return false;
            plugin.blocks.restore(entry.getKey());
            return true;
        });
        ++ticks;
        if (ticks % 5 == 0) bosses.values().forEach(b -> b.breakBlocks(plugin.blocks));
        if (ticks % 10 == 0) plugin.pvp.tick(bosses.values());
        if (ticks % 20 == 0) {
            plugin.blocks.save();
            checkSchedule();
        }
    }

    private void checkSchedule() {
        ZonedDateTime now;
        try {
            now = ZonedDateTime.now(ZoneId.of(plugin.getConfig().getString("timezone", "Europe/Moscow")));
        } catch (Exception e) {
            now = ZonedDateTime.now();
        }
        DayOfWeek day = now.getDayOfWeek();
        String key = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        String stamp = now.toLocalDate() + " " + now.getHour() + ":" + now.getMinute();
        if (stamp.equals(lastFired)) return;

        List<Map<?, ?>> entries = new ArrayList<>(plugin.getConfig().getMapList("schedule." + key));
        ConfigurationSection single = plugin.getConfig().getConfigurationSection("schedule." + key);
        if (single != null) entries.add(single.getValues(false));

        for (Map<?, ?> entry : entries) {
            if (number(entry.get("hour")) != now.getHour() || number(entry.get("minutes")) != now.getMinute()) continue;
            lastFired = stamp;
            if (bosses.values().stream().anyMatch(LeopardBoss::alive)) return;
            spawnByMode();
            return;
        }
    }

    private static int number(Object value) {
        try { return Integer.parseInt(String.valueOf(value).trim()); }
        catch (NumberFormatException e) { return -1; }
    }

    private World spawnWorld() {
        return Bukkit.getWorld(plugin.getConfig().getString("spawn.world", "world"));
    }

    /** Спавн по режиму из конфига: random, fixed или player. */
    void spawnByMode() {
        String mode = plugin.getConfig().getString("spawn.mode", "random").toLowerCase(Locale.ROOT);
        switch (mode) {
            case "fixed" -> spawnFixed();
            case "player" -> spawnNearPlayer();
            default -> spawnRandom();
        }
    }

    private void failed() {
        plugin.getLogger().warning("Барс не заспавнился: проверьте мир, игроков и настройки spawn.");
    }

    void spawnFixed() {
        var cfg = plugin.getConfig();
        World world = spawnWorld();
        if (world == null) { failed(); return; }
        spawn(new Location(world, cfg.getDouble("spawn.x"), cfg.getDouble("spawn.y"), cfg.getDouble("spawn.z")));
    }

    private void spawnNearPlayer() {
        World world = spawnWorld();
        if (world == null) { failed(); return; }
        List<Player> players = new ArrayList<>(world.getPlayers());
        players.removeIf(p -> p.getGameMode() == GameMode.SPECTATOR);
        if (players.isEmpty()) { failed(); return; }
        var random = ThreadLocalRandom.current();
        Location l = players.get(random.nextInt(players.size())).getLocation();
        double angle = random.nextDouble(Math.PI * 2);
        int x = (int) Math.floor(l.getX() + Math.cos(angle) * 14), z = (int) Math.floor(l.getZ() + Math.sin(angle) * 14);
        spawn(new Location(world, x + 0.5, world.getHighestBlockYAt(x, z) + 1, z + 0.5));
    }

    void spawnRandom() {
        World world = spawnWorld();
        if (world == null) { failed(); return; }
        if (searching) return;
        searching = true;
        tryRandom(world, 30, generation);
    }

    private void tryRandom(World world, int attempts, int started) {
        if (started != generation) return;
        if (attempts == 0) { searching = false; failed(); return; }
        var cfg = plugin.getConfig();
        double max = Math.max(1, cfg.getDouble("spawn.random.radius", 2000));
        double min = Math.max(0, Math.min(max - 1, cfg.getDouble("spawn.random.min-radius", 100)));
        var random = ThreadLocalRandom.current();
        double angle = random.nextDouble(Math.PI * 2);
        double distance = Math.sqrt(random.nextDouble(min * min, max * max));
        int x = (int) Math.floor(cfg.getDouble("spawn.random.center-x") + Math.cos(angle) * distance);
        int z = (int) Math.floor(cfg.getDouble("spawn.random.center-z") + Math.sin(angle) * distance);
        // чанк грузится асинхронно, чтобы сервер не зависал
        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (started != generation) return;
            var ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Location at = ground.getLocation().add(0.5, 1, 0.5);
            if (!ground.getType().isSolid() || !world.getWorldBorder().isInside(at)) {
                tryRandom(world, attempts - 1, started);
                return;
            }
            searching = false;
            spawn(at);
        }));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBiteDamage(EntityDamageByEntityEvent e) {
        if (plugin.internalDamage || get(e.getDamager()) == null) return;
        e.setDamage(plugin.getConfig().getDouble("boss.damage", 8));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBite(EntityDamageByEntityEvent e) {
        if (plugin.internalDamage) return;
        LeopardBoss boss = get(e.getDamager());
        if (boss == null || !(e.getEntity() instanceof LivingEntity victim)) return;
        boss.bite();
        if (e.getFinalDamage() > 0) startVampirism(victim, boss);
    }

    private void startVampirism(LivingEntity victim, LeopardBoss boss) {
        BukkitTask old = vampirism.remove(victim.getUniqueId());
        if (old != null) old.cancel();
        if (victim instanceof Player p) plugin.lang.actionBar(p, "vampirism");
        BukkitTask task = new BukkitRunnable() {
            int left = 3;
            @Override public void run() {
                if (!victim.isValid() || victim.isDead()) { cancel(); return; }
                plugin.internalDamage = true;
                try { victim.damage(plugin.getConfig().getDouble("boss.vampirism.damage-per-second", 2)); }
                finally { plugin.internalDamage = false; }
                victim.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, victim.getLocation().add(0, 1, 0), 6, 0.3, 0.4, 0.3, 0);
                double heal = plugin.getConfig().getDouble("boss.vampirism.heal-boss", 0);
                var max = boss.wolf.getAttribute(Attribute.MAX_HEALTH);
                if (heal > 0 && boss.alive() && max != null)
                    boss.wolf.setHealth(Math.min(max.getValue(), boss.wolf.getHealth() + heal));
                if (--left == 0) cancel();
            }
        }.runTaskTimer(plugin, 20L, 20L);
        vampirism.put(victim.getUniqueId(), task);
    }

    @EventHandler
    public void onSnowHit(ProjectileHitEvent e) {
        String type = e.getEntity().getPersistentDataContainer().get(plugin.snowKey, PersistentDataType.STRING);
        if (type == null || !(e.getHitEntity() instanceof LivingEntity victim)) return;
        if (!(e.getEntity().getShooter() instanceof LivingEntity shooter) || victim.equals(shooter)) return;
        var cfg = plugin.getConfig();
        boolean fromBoss = type.equals("boss");
        double damage = cfg.getDouble(fromBoss ? "boss.ultimate.damage" : "items.blizzard_staff.damage", 3);
        double before = victim.getHealth() + victim.getAbsorptionAmount();
        plugin.internalDamage = true;
        try { victim.damage(damage, shooter); }
        finally { plugin.internalDamage = false; }
        // щит, приват или неуязвимость: эффекты не накладываем
        if (victim.getHealth() + victim.getAbsorptionAmount() >= before) return;
        int seconds = cfg.getInt("boss.ultimate.slowness-seconds", 4);
        int level = Math.max(1, cfg.getInt("boss.ultimate.slowness-level", 2));
        victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, seconds * 20, level - 1));
        victim.setFreezeTicks(victim.getMaxFreezeTicks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossHurt(EntityDamageEvent e) {
        LeopardBoss boss = get(e.getEntity());
        if (boss != null) { boss.hurtEffect(); boss.provoke(); }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        BukkitTask bleeding = vampirism.remove(e.getEntity().getUniqueId());
        if (bleeding != null) bleeding.cancel();
        LeopardBoss boss = get(e.getEntity());
        if (boss == null) return;
        int min = Math.max(1, plugin.getConfig().getInt("boss.drop.min", 2));
        int max = Math.max(min, plugin.getConfig().getInt("boss.drop.max", 4));
        int amount = ThreadLocalRandom.current().nextInt(min, max + 1);
        e.getDrops().clear();
        for (int i = 0; i < amount; i++) e.getDrops().add(CustomItem.COLD_SHARD.create(plugin));
        e.setDroppedExp(100);
        boss.die();
        plugin.blocks.restore(boss.wolf.getUniqueId());
    }

    /** Прыжки и тесные места не должны калечить огромного босса. */
    @EventHandler(priority = EventPriority.LOW)
    public void onEnvironment(EntityDamageEvent e) {
        var cause = e.getCause();
        if ((cause == EntityDamageEvent.DamageCause.FALL || cause == EntityDamageEvent.DamageCause.SUFFOCATION)
                && get(e.getEntity()) != null) e.setCancelled(true);
    }

    /** Барса нельзя приручить, покормить или взять на поводок. */
    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        if (get(e.getRightClicked()) != null) e.setCancelled(true);
    }

    /** Барса нельзя запереть в лодке или вагонетке. */
    @EventHandler
    public void onVehicle(VehicleEnterEvent e) {
        if (get(e.getEntered()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onPortal(EntityPortalEvent e) {
        if (get(e.getEntity()) != null) e.setCancelled(true);
    }
}
