package io.github.tlm.folia.open;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;

/** /tlmlib reload：重新释放 B 的模型/runtime 并让 BetterModel 重载模型。 */
final class TlmLibCommand implements BasicCommand {

    private final OpenPlugin plugin;
    private final PackMenu packMenu;
    private final Messages messages;

    TlmLibCommand(OpenPlugin plugin, PackMenu packMenu, Messages messages) {
        this.plugin = plugin;
        this.packMenu = packMenu;
        this.messages = messages;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return PackMenu.allowed(sender);
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!PackMenu.allowed(sender)) {
            sender.sendMessage(messages.component("command.no-permission").color(NamedTextColor.RED));
            return;
        }
        if (args.length == 1 && "packs".equalsIgnoreCase(args[0])) {
            if (sender instanceof Player player) {
                packMenu.open(player);
            } else {
                sender.sendMessage(messages.component("packs.player-only"));
            }
            return;
        }
        if (args.length != 1 || !"reload".equalsIgnoreCase(args[0])) {
            sender.sendMessage(messages.component("command.usage").color(NamedTextColor.YELLOW));
            return;
        }
        sender.sendMessage(messages.component("command.reload-start").color(NamedTextColor.GRAY));
        if (!AssetsInstaller.installChecked(this.plugin, true)) {
            sender.sendMessage(messages.component("command.reload-failed").color(NamedTextColor.RED));
            return;
        }
        try {
            Class<?> type = Class.forName("kr.toxicity.model.api.BetterModel");
            Object platform = type.getMethod("platform").invoke(null);
            Object reloaded = platform.getClass().getMethod("reload").invoke(platform);
            sender.sendMessage(messages.component("command.reload-complete")
                    .append(Component.text("BetterModel=" + reloaded)).color(NamedTextColor.GREEN));
        } catch (ReflectiveOperationException | RuntimeException error) {
            sender.sendMessage(messages.component("command.model-reload-failed")
                    .append(Component.text(String.valueOf(error.getMessage()))).color(NamedTextColor.RED));
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!PackMenu.allowed(source.getSender()) || args.length > 1) {
            return List.of();
        }
        return source.getSender() instanceof Player ? List.of("packs", "reload") : List.of("reload");
    }
}
