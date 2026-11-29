package gg.fotia.chat.menu;

import gg.fotia.chat.FotiaChat;
import gg.fotia.chat.color.ChatColor;
import gg.fotia.chat.util.MessageUtil;
import gg.fotia.vision.api.FotiaVisionMenus;
import java.util.ArrayList;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;

/** 把当前玩家可见的真实颜色交给界面，选择命令仍由聊天插件校验和保存。 */
final class VisionColorChoices {
    private static final LegacyComponentSerializer SAMPLE = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private VisionColorChoices() {}

    static boolean open(FotiaChat plugin, Player player) {
        var service = player.getServer().getServicesManager().load(FotiaVisionMenus.class);
        if (service == null || !service.hasBinding(plugin.getName(), "color-menu")) return false;
        var manager = plugin.getColorManager();
        var current = manager.getPlayerColor(player);
        var values = new ArrayList<String>();
        values.add("choices-v1");
        values.add(current == null ? "" : current.getId());
        for (ChatColor color : manager.getColors().values()) {
            values.add(color.getId());
            values.add(PlainTextComponentSerializer.plainText().serialize(MessageUtil.parse(manager.getDisplayName(player, color))));
            values.add(SAMPLE.serialize(MessageUtil.parse(color.apply("■■■"))));
            values.add(color.hasPermission(player) ? "yes" : "no");
        }
        return FotiaVisionMenus.tryOpen(plugin, player, "color-menu", values.toArray(String[]::new));
    }
}
