package gg.fotia.chat.mention;

import gg.fotia.chat.FotiaChat;
import gg.fotia.chat.manager.ConfigManager;
import gg.fotia.chat.util.LegacyColorConverter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

public class MentionManager {

    private static final String USE_PERMISSION = "fotiachat.mention.use";

    private final FotiaChat plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final PlainTextComponentSerializer plainText = PlainTextComponentSerializer.plainText();
    private String warnedInvalidSound;
    private final AtomicLong revision = new AtomicLong();
    private Index cached;

    private record Index(long revision, int count, boolean bareNames, Map<String, UUID> ids,
                         MentionMatcher.Compiled matcher) {}

    public void invalidate() {
        revision.incrementAndGet();
    }

    private Index index(Collection<? extends Player> players, boolean bareNames, boolean useCache) {
        long current = revision.get();
        if (useCache && cached != null && cached.revision() == current
                && cached.count() == players.size() && cached.bareNames() == bareNames) return cached;

        Map<String, UUID> ids = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(players.size());
        for (Player player : players) {
            String name = gg.fotia.basictool.bridge.PaperNickBridge.name("FotiaChat", player);
            if (ids.putIfAbsent(name.toLowerCase(Locale.ROOT), player.getUniqueId()) == null) names.add(name);
        }
        Index index = new Index(current, players.size(), bareNames, Map.copyOf(ids), MentionMatcher.compile(names, bareNames));
        if (useCache) cached = index;
        return index;
    }

    public MentionManager(FotiaChat plugin) {
        this.plugin = plugin;
    }

    public Result apply(Player sender, Component message, Collection<? extends Player> onlinePlayers) {
        return apply(sender, message, onlinePlayers, sender);
    }

    public Result apply(Player sender, Component message, Collection<? extends Player> onlinePlayers, Player viewer) {
        return render(sender, prepare(sender, message, onlinePlayers), viewer);
    }

    public MentionPlan prepare(Player sender, Component message, Collection<? extends Player> onlinePlayers) {
        return prepare(sender, message, onlinePlayers, false);
    }

    // 仅用于由进退服、改名事件维护的完整在线名单。外部调用可传入任意玩家子集。
    public MentionPlan prepareOnline(Player sender, Component message, Collection<? extends Player> onlinePlayers) {
        return prepare(sender, message, onlinePlayers, true);
    }

    private MentionPlan prepare(Player sender, Component message, Collection<? extends Player> onlinePlayers, boolean useCache) {
        ConfigManager config = plugin.getConfigManager();
        Component safeMessage = message == null ? Component.empty() : message;
        boolean hasPermission = sender != null && sender.hasPermission(USE_PERMISSION);
        int onlinePlayerCount = onlinePlayers == null ? 0 : onlinePlayers.size();
        if (config.isDebugMode()) {
            plugin.getLogger().info("艾特解析前置: enabled=" + config.isMentionEnabled()
                    + ", sender=" + (sender == null ? "null" : sender.getName())
                    + ", permission=" + hasPermission
                    + ", onlinePlayers=" + onlinePlayerCount
                    + ", message=" + plainText.serialize(safeMessage));
        }
        if (!config.isMentionEnabled() || sender == null || !hasPermission || onlinePlayerCount == 0) {
            return new MentionPlan(safeMessage, List.of(), Set.of());
        }

        String text = plainText.serialize(safeMessage);
        boolean bareNames = config.isMentionAutoDetectPlayerName();
        if (text.isEmpty() || (!bareNames && text.indexOf('@') < 0)) {
            return new MentionPlan(safeMessage, List.of(), Set.of());
        }
        Index index = index(onlinePlayers, bareNames, useCache);
        List<MentionMatcher.Match> matches = index.matcher().find(text);
        if (config.isDebugMode()) {
            plugin.getLogger().info("艾特匹配结果: candidates=" + index.ids().keySet() + ", matches=" + matches);
        }
        Set<UUID> mentionedPlayers = matches.stream().map(MentionMatcher.Match::playerName)
                .map(name -> index.ids().get(name.toLowerCase(Locale.ROOT)))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        return new MentionPlan(safeMessage, matches, mentionedPlayers);
    }

    public Result render(Player sender, MentionPlan plan, Player viewer) {
        MentionComponentDecorator.Result decorated = MentionComponentDecorator.decorate(
                plan.message(), plan.matches(), name -> createMentionComponent(sender, name, viewer));
        return new Result(decorated.component(), plan.mentionedPlayers());
    }

    public boolean startsWithOnlineMention(Player sender, String text, Collection<? extends Player> players) {
        ConfigManager config = plugin.getConfigManager();
        return config.isMentionEnabled() && sender.hasPermission(USE_PERMISSION)
                && index(players, config.isMentionAutoDetectPlayerName(), true).matcher().startsWithMention(text);
    }

    public void notify(Player player) {
        ConfigManager config = plugin.getConfigManager();
        if (player == null || !config.isMentionSoundEnabled() || !gg.fotia.chat.api.PlayerPreferences.sound(player)) {
            return;
        }

        String soundName = config.getMentionSoundName();
        try {
            Sound sound = Sound.valueOf(soundName.toUpperCase(Locale.ROOT));
            player.playSound(
                    player.getLocation(),
                    sound,
                    config.getMentionSoundVolume(),
                    config.getMentionSoundPitch()
            );
            warnedInvalidSound = null;
        } catch (IllegalArgumentException exception) {
            if (!soundName.equals(warnedInvalidSound)) {
                warnedInvalidSound = soundName;
                plugin.getLogger().warning("无效的艾特提示音: " + soundName);
            }
        }
    }

    private Component createMentionComponent(Player sender, String playerName, Player viewer) {
        ConfigManager config = plugin.getConfigManager();
        Component mention = parseConfiguredText(
                plugin.getMessageManager().resolveConfigured(viewer, config.getMentionDisplay()),
                sender,
                playerName
        );
        List<String> hoverLines = config.getMentionHover().stream()
                .map(line -> plugin.getMessageManager().resolveConfigured(viewer, line))
                .toList();
        if (hoverLines.isEmpty()) {
            return mention;
        }

        Component hover = Component.empty();
        for (int index = 0; index < hoverLines.size(); index++) {
            if (index > 0) {
                hover = hover.append(Component.newline());
            }
            hover = hover.append(parseConfiguredText(hoverLines.get(index), sender, playerName));
        }
        return mention.hoverEvent(HoverEvent.showText(hover));
    }

    private Component parseConfiguredText(String text, Player sender, String playerName) {
        String resolved = (text == null ? "" : text)
                .replace("{player}", playerName)
                .replace("{sender}", gg.fotia.basictool.bridge.PaperNickBridge.name("FotiaChat", sender));
        try {
            return miniMessage.deserialize(LegacyColorConverter.convertToMiniMessage(resolved));
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("艾特文本格式无效: " + exception.getMessage());
            return Component.text("@" + playerName);
        }
    }

    public record Result(Component component, Set<UUID> mentionedPlayers) {
    }
}
