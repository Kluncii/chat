package me.snow.leopard;

import java.util.List;
import java.util.Locale;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Все тексты берутся из config.yml в формате MiniMessage. Пустая строка = сообщение выключено. */
final class Lang {
    private final SnowLeopardPlugin plugin;

    Lang(SnowLeopardPlugin plugin) { this.plugin = plugin; }

    String raw(String key) {
        // без второго аргумента: тогда недостающие ключи берутся из config.yml внутри jar
        String s = plugin.getConfig().getString("messages." + key);
        return s == null ? "" : s;
    }

    List<String> list(String key) { return plugin.getConfig().getStringList("messages." + key); }

    /** pairs: имя, значение, имя, значение... В тексте пишутся как <имя>. */
    static Component parse(String text, Object... pairs) {
        TagResolver.Builder tags = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2)
            tags.resolver(Placeholder.unparsed(String.valueOf(pairs[i]), String.valueOf(pairs[i + 1])));
        return MiniMessage.miniMessage().deserialize(text, tags.build())
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    Component get(String key, Object... pairs) { return parse(raw(key), pairs); }

    void send(CommandSender to, String key, Object... pairs) {
        if (!raw(key).isBlank()) to.sendMessage(get(key, pairs));
    }

    void actionBar(Player to, String key, Object... pairs) {
        if (!raw(key).isBlank()) to.sendActionBar(get(key, pairs));
    }

    void broadcast(String key, Object... pairs) {
        if (!raw(key).isBlank()) plugin.getServer().broadcast(get(key, pairs));
    }

    BossBar.Color barColor(String path, BossBar.Color fallback) {
        try {
            return BossBar.Color.valueOf(String.valueOf(plugin.getConfig().getString(path)).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
