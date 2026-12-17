package me.snow.leopard;

import java.io.File;
import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.util.BoundingBox;

/** Ломает блоки для барса и возвращает их. Список дублируется в broken.yml на случай краша. */
final class BlockRestorer implements Listener {
    private record Pos(String world, int x, int y, int z) {
        static Pos of(Block b) { return new Pos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()); }
    }
    private record Saved(UUID owner, String data) { }

    private static final BlockFace[] SIDES = {
        BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private final SnowLeopardPlugin plugin;
    private final Map<Pos, Saved> broken = new HashMap<>();
    private final File file;
    private boolean dirty;

    BlockRestorer(SnowLeopardPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "broken.yml");
    }

    private boolean listed(Material type, String path) {
        for (String entry : plugin.getConfig().getStringList(path)) {
            String name = entry.trim().toLowerCase(Locale.ROOT);
            if (name.startsWith("#")) {
                NamespacedKey key = NamespacedKey.fromString(name.substring(1));
                org.bukkit.Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
                if (tag != null && tag.isTagged(type)) return true;
            } else if (type == Material.matchMaterial(name)) {
                return true;
            }
        }
        return false;
    }

    /** any = true: барс застрял и ломает всё, кроме never-break. */
    void breakIn(UUID owner, World world, BoundingBox box, int minY, boolean any) {
        boolean sound = false;
        for (int x = floor(box.getMinX()); x <= floor(box.getMaxX()); x++)
            for (int y = minY; y <= floor(box.getMaxY()); y++)
                for (int z = floor(box.getMinZ()); z <= floor(box.getMaxZ()); z++) {
                    Block b = world.getBlockAt(x, y, z);
                    Material type = b.getType();
                    if (type.isAir() || b.isLiquid()) continue;
                    if (!listed(type, "block-breaking.blocks") && !(any && type.isSolid())) continue;
                    if (listed(type, "block-breaking.never-break") || b.getState() instanceof TileState) continue;
                    BlockData data = b.getBlockData();
                    Block other = null;
                    if (data instanceof Bisected half && !(data instanceof Stairs) && !(data instanceof TrapDoor)) {
                        Block near = b.getRelative(half.getHalf() == Bisected.Half.TOP ? BlockFace.DOWN : BlockFace.UP);
                        if (near.getType() == type) other = near;
                    }
                    if (!sound) {
                        world.playSound(b.getLocation(), data.getSoundGroup().getBreakSound(), 1f, 0.8f);
                        sound = true;
                    }
                    world.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 8, 0.3, 0.3, 0.3, data);
                    take(owner, b);
                    if (other != null) take(owner, other);
                }
    }

    private static int floor(double d) { return (int) Math.floor(d); }

    private void take(UUID owner, Block b) {
        Pos pos = Pos.of(b);
        // игрок заново застроил дыру: отдаём его блок дропом, оригинал уже запомнен
        if (broken.containsKey(pos)) b.breakNaturally();
        else broken.put(pos, new Saved(owner, b.getBlockData().getAsString()));
        b.setType(Material.AIR, false);
        dirty = true;
    }

    void restore(UUID owner) { restoreIf(s -> s.owner().equals(owner)); }

    void restoreAll() { restoreIf(s -> true); }

    private void restoreIf(java.util.function.Predicate<Saved> filter) {
        List<Map.Entry<Pos, Saved>> list = new ArrayList<>();
        for (var e : broken.entrySet()) if (filter.test(e.getValue())) list.add(Map.entry(e.getKey(), e.getValue()));
        if (list.isEmpty()) return;
        list.sort(Comparator.comparingInt(e -> e.getKey().y()));   // снизу вверх
        for (var e : list) {
            Pos p = e.getKey();
            World world = Bukkit.getWorld(p.world());
            if (world == null) continue;
            Block b = world.getBlockAt(p.x(), p.y(), p.z());
            if (!b.getType().isAir() && !b.isLiquid()) b.breakNaturally();
            b.setBlockData(Bukkit.createBlockData(e.getValue().data()), false);
            broken.remove(p);
        }
        dirty = true;
        save();
    }

    void save() {
        if (!dirty) return;
        List<String> lines = new ArrayList<>();
        broken.forEach((p, s) -> lines.add(p.world() + ";" + p.x() + ";" + p.y() + ";" + p.z() + ";" + s.owner() + ";" + s.data()));
        var yml = new YamlConfiguration();
        yml.set("blocks", lines);
        try { yml.save(file); dirty = false; }
        catch (IOException e) { plugin.getLogger().warning("Не удалось сохранить broken.yml: " + e.getMessage()); }
    }

    /** После краша или перезапуска возвращает всё, что не успели вернуть. */
    void recover() {
        if (!file.exists()) return;
        for (String line : YamlConfiguration.loadConfiguration(file).getStringList("blocks")) {
            String[] a = line.split(";", 6);
            broken.put(new Pos(a[0], Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])),
                    new Saved(UUID.fromString(a[4]), a[5]));
        }
        restoreAll();
    }

    private boolean nearHole(Block b) {
        for (BlockFace face : SIDES) if (broken.containsKey(Pos.of(b.getRelative(face)))) return true;
        return false;
    }

    // Пока дыры открыты, окружающие блоки не должны осыпаться, а вода - затекать
    @EventHandler(ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent e) {
        if (!broken.isEmpty() && nearHole(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (!broken.isEmpty() && broken.containsKey(Pos.of(e.getToBlock()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityChangeBlockEvent e) {
        if (!broken.isEmpty() && e.getEntity() instanceof FallingBlock
                && broken.containsKey(Pos.of(e.getBlock().getRelative(BlockFace.DOWN)))) e.setCancelled(true);
    }
}
