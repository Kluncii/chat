package me.snow.leopard;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Невидимый волк отвечает за ИИ и хитбокс, а модель собрана из ItemDisplay. */
final class LeopardBoss {
    private static final String[] MODELS = {
        "leopard_body", "leopard_neck", "leopard_head", "leopard_jaw",
        "leopard_front_upper", "leopard_lower", "leopard_back_upper", "leopard_lower",
        "leopard_front_upper", "leopard_lower", "leopard_back_upper", "leopard_lower",
        "leopard_tail", "leopard_tail", "leopard_tail", "leopard_tail_tip"
    };
    private static final int ULT_TICKS = 30, DEATH_TICKS = 40, CROUCH_TICKS = 14;

    // bodyY, bodyPitch, neck, head, headYaw, fUp, fLow, bUp, bLow, t1, t2, t3, t4, curl
    private static final float[] STAND = {19, 0, -.75f, 0, 0, .08f, -.06f, -.3f, .3f, -.7f, -.25f, .35f, .6f, .05f};
    private static final float[] SIT = {13, -.75f, -1f, .05f, 0, 0, 0, -1.45f, 1f, -.9f, -.1f, 0, 0, .6f};
    private static final float[] LIE = {6.5f, 0, -.7f, 0, 0, 1.3f, -1.55f, -1.35f, 1.5f, -.35f, -.1f, 0, 0, .55f};
    private static final float[] SLEEP = {6.5f, 0, .7f, .15f, .5f, 1.3f, -1.55f, -1.35f, 1.5f, -.35f, -.1f, 0, 0, .8f};
    private static final float[] CROUCH = {13, .1f, -.3f, 0, 0, -.8f, 1f, -.9f, .9f, .1f, .1f, .1f, .2f, 0};
    private static final float[] LEAP = {19, .15f, -.3f, 0, 0, -1.2f, -1.45f, 1.1f, 1.35f, .25f, .15f, .1f, .15f, 0};
    private static final float[] REAR = {22, -.6f, -.8f, -.1f, 0, -1f, -.3f, -.3f, .3f, -.3f, .1f, .3f, .4f, .05f};

    private enum Rest { STAND, SIT, LIE, SLEEP }

    private final float[] pose = STAND.clone();
    private Rest rest = Rest.STAND;
    private int restTicks, provokedTicks, crouchTicks, leapTicks, leapCooldown = 60;
    private boolean eyesClosed;
    private TextDisplay snore;

    private final SnowLeopardPlugin plugin;
    final Wolf wolf;
    private final List<ItemDisplay> parts = new ArrayList<>();
    private final BossBar bar;
    private final Set<Player> viewers = new HashSet<>();
    private final float size;
    private Location last;
    private Chunk ticket;
    private int age, biteTicks, ultTicks, ultCooldown = 100, deathTicks, frozenTicks;
    private float phase, walk;

    LeopardBoss(SnowLeopardPlugin plugin, Location at) {
        this.plugin = plugin;
        var cfg = plugin.getConfig();
        size = (float) cfg.getDouble("boss.size", 2.5);
        Component name = Lang.parse(String.valueOf(cfg.getString("boss.name")));
        double health = Math.max(1, Math.min(1024, cfg.getDouble("boss.health", 300)));

        wolf = at.getWorld().spawn(at, Wolf.class, w -> {
            w.setAdult();
            w.setInvisible(true);
            w.setSilent(true);
            w.setPersistent(false);
            w.setRemoveWhenFarAway(false);
            w.customName(name);
            w.getPersistentDataContainer().set(plugin.bossKey, PersistentDataType.BYTE, (byte) 1);
            attribute(w, Attribute.MAX_HEALTH, health);
            attribute(w, Attribute.SCALE, 1.6 * size);
            attribute(w, Attribute.MOVEMENT_SPEED, cfg.getDouble("boss.speed", 0.36));
            attribute(w, Attribute.FOLLOW_RANGE, cfg.getDouble("boss.follow-range", 32));
            attribute(w, Attribute.ATTACK_DAMAGE, cfg.getDouble("boss.damage", 8));
            attribute(w, Attribute.KNOCKBACK_RESISTANCE, 0.7);
            w.setHealth(health);
        });
        last = wolf.getLocation();

        for (String model : MODELS) {
            ItemStack stack = model(model);
            Location l = last.clone();
            l.setPitch(0);
            parts.add(l.getWorld().spawn(l, ItemDisplay.class, d -> {
                d.setItemStack(stack);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setPersistent(false);
                d.setTeleportDuration(2);
                d.setInterpolationDuration(2);
                d.setBillboard(Display.Billboard.FIXED);
            }));
        }
        bar = BossBar.bossBar(name, 1f, plugin.lang.barColor("boss.bar-color", BossBar.Color.WHITE), BossBar.Overlay.NOTCHED_10);
        holdChunk();
        animate();
    }

    private static void attribute(Wolf w, Attribute type, double value) {
        var instance = w.getAttribute(type);
        if (instance != null) instance.setBaseValue(value);
    }

    boolean alive() { return deathTicks == 0 && wolf.isValid() && !wolf.isDead(); }

    int age() { return age; }

    private Location checkedAt;
    private int stuck;

    /** Раз в 5 тиков: расчищает путь, а если барс застрял - ломает преграду вокруг себя. */
    void breakBlocks(BlockRestorer restorer) {
        if (!alive() || !plugin.getConfig().getBoolean("block-breaking.enabled", true)) return;
        Location at = wolf.getLocation();
        var target = wolf.getTarget();
        boolean chasing = target != null && target.getWorld().equals(at.getWorld()) && rest == Rest.STAND
                && frozenTicks == 0 && ultTicks == 0 && crouchTicks == 0 && leapTicks == 0
                && (target.getLocation().distanceSquared(at) > 16 || !wolf.hasLineOfSight(target));
        boolean still = checkedAt != null && checkedAt.getWorld().equals(at.getWorld())
                && Math.hypot(checkedAt.getX() - at.getX(), checkedAt.getZ() - at.getZ()) < 0.3;
        checkedAt = at;
        stuck = chasing && still ? stuck + 5 : 0;
        boolean any = stuck >= 20 && plugin.getConfig().getBoolean("block-breaking.break-any-when-stuck", true);

        var box = wolf.getBoundingBox();
        int minY = (int) Math.floor(box.getMinY() + 0.6);   // пол под лапами не трогаем
        box.expand(0.7, 0, 0.7);
        if (any) {
            box.expand(0, 0, 0, 0, 1, 0);
            box.expandDirectional(target.getLocation().toVector().subtract(at.toVector()).setY(0).normalize().multiply(1.2));
        }
        restorer.breakIn(wolf.getUniqueId(), wolf.getWorld(), box, minY, any);
    }

    /** Будит барса и заставляет искать обидчика. */
    void provoke() {
        provokedTicks = 200;
        rest = Rest.STAND;
        restTicks = 0;
    }

    void bite() {
        biteTicks = 12;
        wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_CAT_HISS, 1.5f, 0.6f);
    }

    void freeze(int ticks) {
        frozenTicks = Math.max(frozenTicks, ticks);
        wolf.setAware(false);
        wolf.setVelocity(new Vector());
        provoke();
    }

    void hurtEffect() {
        wolf.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, wolf.getLocation().add(0, size * 0.8, 0), 3, 0.3, 0.2, 0.3, 0);
    }

    void die() {
        if (deathTicks > 0) return;
        deathTicks = 1;
        rest = Rest.STAND;
        leapTicks = crouchTicks = ultTicks = 0;
        if (snore != null) { snore.remove(); snore = null; }
        last = wolf.getLocation();
        hideBar();
        last.getWorld().playSound(last, Sound.ENTITY_POLAR_BEAR_DEATH, 2f, 1.2f);
    }

    /** @return false, когда босса нужно убрать из списка. */
    boolean tick() {
        age++;
        if (deathTicks > 0) {
            deathTicks++;
            if (age % 2 == 0) animate();
            if (deathTicks < DEATH_TICKS) return true;
            last.getWorld().spawnParticle(Particle.SNOWFLAKE, last.clone().add(0, 0.5, 0), 80, 0.6, 0.4, 0.6, 0.05);
            remove();
            return false;
        }
        if (!wolf.isValid()) { remove(); return false; }

        Location now = wolf.getLocation();
        float moved = now.getWorld().equals(last.getWorld())
                ? (float) Math.hypot(now.getX() - last.getX(), now.getZ() - last.getZ()) : 0;
        last = now;
        walk += (Math.min(1f, moved * 8) - walk) * 0.3f;
        phase += moved * 4.5f / size;

        if (frozenTicks > 0) {
            --frozenTicks;
        } else {
            think();
        }
        // ИИ выключен, пока барс отдыхает, колдует, прыгает или заморожен
        boolean aware = rest == Rest.STAND && frozenTicks == 0 && ultTicks == 0 && crouchTicks == 0 && leapTicks == 0;
        if (wolf.isAware() != aware) wolf.setAware(aware);
        snore();
        if (biteTicks > 0) biteTicks--;
        if (age % 2 == 0) animate();
        if (age % 10 == 0) { updateBar(); holdChunk(); }
        return true;
    }

    private void think() {
        var cfg = plugin.getConfig();
        if (provokedTicks > 0) provokedTicks--;
        boolean resting = rest != Rest.STAND;
        double follow = cfg.getDouble("boss.follow-range", 32);
        double range = resting && provokedTicks == 0 ? cfg.getDouble("boss.sleep.wake-range", 10) : follow;
        Player target = nearestTarget(range);

        if (ultCooldown > 0) ultCooldown--;
        if (leapCooldown > 0) leapCooldown--;
        if (leapTicks > 0) { leap(); return; }

        if (target == null) {
            if (age % 10 == 0) { wolf.setTarget(null); wolf.setAngry(false); }
            idle();
            return;
        }
        if (resting) {   // проснулся
            rest = Rest.STAND;
            wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_CAT_HISS, 2f, 0.5f);
        }
        restTicks = 0;
        if (age % 10 == 0 && ultTicks == 0 && crouchTicks == 0) {
            wolf.setAngry(true);
            wolf.setTarget(target);
        }
        if (crouchTicks > 0) {
            face(target);
            if (++crouchTicks > CROUCH_TICKS) jump(target);
            return;
        }
        double distance = target.getLocation().distance(wolf.getLocation());
        if (ultTicks == 0 && leapCooldown == 0 && wolf.isOnGround() && wolf.hasLineOfSight(target)
                && distance >= 6 && distance <= cfg.getDouble("boss.leap.range", 14)) {
            crouchTicks = 1;
            wolf.getPathfinder().stopPathfinding();
            wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_CAT_HISS, 2f, 0.7f);
            return;
        }
        if (ultTicks == 0 && ultCooldown == 0 && wolf.hasLineOfSight(target)
                && distance <= cfg.getDouble("boss.ultimate.range", 18)) {
            ultTicks = 1;
            ultCooldown = cfg.getInt("boss.ultimate.cooldown-seconds", 12) * 20;
            wolf.getPathfinder().stopPathfinding();
            wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 2f, 1.4f);
        }
        if (ultTicks == 0) return;

        face(target);
        wolf.getWorld().spawnParticle(Particle.SNOWFLAKE, mouth(), 6, 0.3, 0.3, 0.3, 0.02);
        if (ultTicks == 20) throwSnow(target);
        if (++ultTicks > ULT_TICKS) ultTicks = 0;
    }

    private void face(Player target) {
        Vector d = target.getLocation().toVector().subtract(wolf.getLocation().toVector());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.getX(), d.getZ()));
        wolf.setRotation(yaw, 0);
        wolf.setBodyYaw(yaw);
    }

    /** Без цели: бродит, потом садится, ложится и засыпает. */
    private void idle() {
        ultTicks = 0;
        crouchTicks = 0;
        if (!plugin.getConfig().getBoolean("boss.sleep.enabled", true) || provokedTicks > 0 || !wolf.isOnGround()) return;
        restTicks++;
        Rest next = restTicks > 500 ? Rest.SLEEP : restTicks > 340 ? Rest.LIE : restTicks > 200 ? Rest.SIT : Rest.STAND;
        if (next != rest) {
            rest = next;
            wolf.getPathfinder().stopPathfinding();
        }
    }

    private void jump(Player target) {
        crouchTicks = 0;
        leapTicks = 1;
        leapCooldown = plugin.getConfig().getInt("boss.leap.cooldown-seconds", 9) * 20;
        Vector d = target.getLocation().toVector().subtract(wolf.getLocation().toVector());
        double flat = Math.hypot(d.getX(), d.getZ());
        double speed = Math.min(1.9, flat / 9.1);          // ~18 тиков полёта
        Vector v = new Vector(d.getX(), 0, d.getZ()).normalize().multiply(speed);
        v.setY(Math.min(1.1, 0.75 + Math.max(0, d.getY()) * 0.06));
        wolf.setVelocity(v);
        wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 2f, 1.7f);
    }

    private void leap() {
        leapTicks++;
        if (leapTicks < 6 || (!wolf.isOnGround() && !wolf.isInWater() && leapTicks < 60)) return;
        leapTicks = 0;
        Location at = wolf.getLocation();
        at.getWorld().spawnParticle(Particle.SNOWFLAKE, at, 120, 1.5 * size / 2, 0.2, 1.5 * size / 2, 0.12);
        at.getWorld().playSound(at, Sound.BLOCK_SNOW_BREAK, 3f, 0.5f);
        double radius = 1.5 * size;
        double damage = plugin.getConfig().getDouble("boss.leap.damage", 10);
        for (Player p : at.getWorld().getPlayers()) {
            if (p.isDead() || (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE)) continue;
            if (p.getLocation().distanceSquared(at) > radius * radius) continue;
            double before = p.getHealth() + p.getAbsorptionAmount();
            plugin.internalDamage = true;
            try { p.damage(damage, wolf); }
            finally { plugin.internalDamage = false; }
            if (p.getHealth() + p.getAbsorptionAmount() < before) {
                Vector push = p.getLocation().toVector().subtract(at.toVector()).setY(0);
                if (push.lengthSquared() > 0.01) p.setVelocity(push.normalize().multiply(0.8).setY(0.5));
            }
        }
    }

    private void snore() {
        boolean sleeping = rest == Rest.SLEEP && frozenTicks == 0;
        if (!sleeping) {
            if (snore != null) { snore.remove(); snore = null; }
            return;
        }
        double yaw = Math.toRadians(wolf.getBodyYaw());
        int cycle = age % 60;
        Location above = wolf.getLocation().add(-Math.sin(yaw) * size, size * 1.1 + cycle * 0.015, Math.cos(yaw) * size);
        above.setYaw(0);
        above.setPitch(0);
        if (snore == null || !snore.isValid()) {
            snore = wolf.getWorld().spawn(above, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.CENTER);
                d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                d.setTeleportDuration(2);
            });
        }
        if (age % 2 == 0) snore.teleport(above);
        var frames = plugin.lang.list("snore");
        if (cycle % 20 == 0 && !frames.isEmpty()) snore.text(Lang.parse(frames.get(cycle / 20 % frames.size())));
        if (cycle == 0) wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_FOX_SLEEP, 2.5f, 0.6f);
    }

    private Location mouth() {
        Location l = wolf.getLocation();
        double yaw = Math.toRadians(wolf.getBodyYaw());
        return l.add(-Math.sin(yaw) * 1.3 * size, 1.6 * size, Math.cos(yaw) * 1.3 * size);
    }

    private void throwSnow(Player target) {
        Vector aim = target.getEyeLocation().add(0, -0.4, 0).toVector().subtract(mouth().toVector());
        double distance = aim.length();
        aim.normalize();
        int count = plugin.getConfig().getInt("boss.ultimate.snowballs", 7);
        for (int i = 0; i < count; i++) {
            Vector v = aim.clone().multiply(1.3).add(new Vector(rnd(), rnd(), rnd()))
                    .add(new Vector(0, distance * 0.012, 0));
            Snowball ball = wolf.getWorld().spawn(mouth(), Snowball.class);
            ball.setShooter(wolf);
            ball.setVelocity(v);
            ball.getPersistentDataContainer().set(plugin.snowKey, PersistentDataType.STRING, "boss");
        }
        wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 2f, 0.5f);
    }

    private static double rnd() { return (Math.random() - 0.5) * 0.25; }

    private Player nearestTarget(double range) {
        Player best = null;
        double bestSq = range * range;
        for (Player p : wolf.getWorld().getPlayers()) {
            if (p.isDead() || (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE)) continue;
            double sq = p.getLocation().distanceSquared(wolf.getLocation());
            if (sq < bestSq) { best = p; bestSq = sq; }
        }
        return best;
    }

    // ---------- анимации ----------
    private void animate() {
        float t = age * 0.1f;
        boolean dying = deathTicks > 0;
        float[] goal = dying ? LIE
                : leapTicks > 0 ? LEAP
                : crouchTicks > 0 ? CROUCH
                : ultTicks > 0 && ultTicks < ULT_TICKS - 8 ? REAR
                : switch (rest) { case SIT -> SIT; case LIE -> LIE; case SLEEP -> SLEEP; default -> STAND; };
        float blend = leapTicks > 0 || crouchTicks > 0 || ultTicks > 0 ? 0.35f : 0.16f;
        for (int i = 0; i < pose.length; i++) pose[i] += (goal[i] - pose[i]) * blend;

        boolean closed = rest == Rest.SLEEP || dying;
        if (closed != eyesClosed) {
            eyesClosed = closed;
            parts.get(2).setItemStack(model(closed ? "leopard_head_sleep" : "leopard_head"));
        }

        float walking = leapTicks > 0 || rest != Rest.STAND ? 0 : walk;
        float swing = (float) Math.sin(phase) * 0.55f * walking;
        float knee = (float) Math.cos(phase) * 0.35f * walking;
        float breath = (float) Math.sin(rest == Rest.SLEEP ? t * 0.6f : t) * (rest == Rest.SLEEP ? 0.6f : 0.25f);
        float bite = biteTicks > 0 ? (float) Math.sin(Math.PI * (12 - biteTicks) / 12.0) : 0;
        float death = dying ? Math.min(1, deathTicks / 20f) : 0;
        float jaw = biteTicks > 5 ? 0.6f : ultTicks > 0 ? 0.5f : death * 0.3f;

        Quaternionf root = new Quaternionf().rotateZ(death * 1.45f);   // падение на бок
        Vector3f anchor = new Vector3f(0, 8, 0);
        Vector3f offset = new Vector3f(0, -death * 3, bite * 2.5f);

        float bodyPitch = pose[1];
        Vector3f body = new Vector3f(0, pose[0] + breath, 0);
        place(0, body, rot(bodyPitch, 0), root, anchor, offset);

        Vector3f neck = onBody(body, bodyPitch, 0, 2.5f, 9);
        Quaternionf neckRot = rot(pose[2] + bite * 0.3f, 0);
        place(1, neck, neckRot, root, anchor, offset);
        Vector3f head = neckRot.transform(new Vector3f(0, 0, 7)).add(neck);
        float look = rest == Rest.SLEEP ? 0 : (float) Math.sin(t * 0.37f) * 0.2f * (1 - walking);
        Quaternionf headRot = rot(pose[3] + bite * 0.15f, pose[4] + look);
        place(2, head, headRot, root, anchor, offset);
        Vector3f hinge = headRot.transform(new Vector3f(0, -3, 3)).add(head);
        place(3, hinge, new Quaternionf(headRot).rotateX(jaw), root, anchor, offset);

        int index = 4;
        for (int side = 1; side >= -1; side -= 2) {
            for (boolean front : new boolean[]{true, false}) {
                float s = swing * side * (front ? 1 : -1);
                float up = pose[front ? 5 : 7] + s;
                float low = pose[front ? 6 : 8] + s + Math.max(0, knee * side * (front ? -1 : 1));
                Vector3f hip = onBody(body, bodyPitch, 5.2f * side, -3, front ? 8 : -8);
                place(index++, hip, rot(up, 0), root, anchor, offset);
                Vector3f joint = rot(up, 0).transform(new Vector3f(0, -8, 0)).add(hip);
                place(index++, joint, rot(low, 0), root, anchor, offset);
            }
        }

        Vector3f joint = onBody(body, bodyPitch, 0, 2, -11);
        float wag = rest == Rest.SLEEP ? 0.02f : 0.12f;
        for (int i = 0; i < 4; i++) {
            Quaternionf q = rot(pose[9 + i], pose[13] * i + (float) Math.sin(t * 1.3f - i * 0.8f) * wag * (i + 1));
            place(12 + i, joint, q, root, anchor, offset);
            joint = q.transform(new Vector3f(0, 0, -7.3f)).add(joint);
        }
    }

    private static Vector3f onBody(Vector3f body, float pitch, float x, float y, float z) {
        return new Quaternionf().rotateX(pitch).transform(new Vector3f(x, y, z)).add(body);
    }

    private static Quaternionf rot(float pitch, float yaw) {
        return new Quaternionf().rotateY(yaw).rotateX(pitch);
    }

    private static ItemStack model(String name) {
        ItemStack stack = new ItemStack(Material.PAPER);
        var meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("snowleopard", name));
        stack.setItemMeta(meta);
        return stack;
    }

    private void place(int index, Vector3f pivot, Quaternionf local, Quaternionf root, Vector3f anchor, Vector3f offset) {
        ItemDisplay d = parts.get(index);
        if (!d.isValid()) return;
        Vector3f pos = root.transform(new Vector3f(pivot).sub(anchor)).add(anchor).add(offset).mul(size / 16f);
        Location l = last.clone();
        l.setYaw(deathTicks > 0 ? d.getLocation().getYaw() : wolf.getBodyYaw());
        l.setPitch(0);
        d.teleport(l);
        d.setInterpolationDelay(0);
        d.setTransformation(new Transformation(pos, new Quaternionf(root).mul(local),
                new Vector3f(size, size, size), new Quaternionf()));
    }

    // ---------- служебное ----------
    private void updateBar() {
        var max = wolf.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) bar.progress((float) Math.max(0, Math.min(1, wolf.getHealth() / max.getValue())));
        Set<Player> near = new HashSet<>();
        for (Player p : wolf.getWorld().getPlayers())
            if (p.getLocation().distanceSquared(wolf.getLocation()) < 48 * 48) near.add(p);
        for (Player p : near) if (viewers.add(p)) p.showBossBar(bar);
        viewers.removeIf(p -> {
            if (near.contains(p)) return false;
            p.hideBossBar(bar);
            return true;
        });
    }

    private void hideBar() {
        viewers.forEach(p -> p.hideBossBar(bar));
        viewers.clear();
    }

    private void holdChunk() {
        Chunk c = wolf.getLocation().getChunk();
        if (c.equals(ticket)) return;
        c.addPluginChunkTicket(plugin);
        if (ticket != null) ticket.removePluginChunkTicket(plugin);
        ticket = c;
    }

    void remove() {
        hideBar();
        if (snore != null) snore.remove();
        parts.forEach(ItemDisplay::remove);
        if (wolf.isValid() && !wolf.isDead()) wolf.remove();
        if (ticket != null) ticket.removePluginChunkTicket(plugin);
        ticket = null;
    }
}
