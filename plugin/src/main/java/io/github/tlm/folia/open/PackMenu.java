package io.github.tlm.folia.open;

import io.github.tlm.folia.api.TLMContentContract;
import io.github.tlm.folia.open.PackSettings.Kind;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class PackMenu implements Listener {

    private final PackLayout layout;

    private record Entry(Kind kind, String id, boolean configuredDisabled, boolean appliedDisabled) {
    }

    private record Page(Kind kind, int number, int last, List<Entry> entries) {
    }

    private static final class Session implements InventoryHolder {
        final Page page;
        final Inventory inventory;
        boolean busy;

        Session(Page page, Component title, int size) {
            this.page = page;
            inventory = Bukkit.createInventory(this, size, title);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final OpenPlugin plugin;
    private final Messages messages;

    PackMenu(OpenPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
        this.layout = PackLayout.load(plugin);
    }

    static boolean allowed(CommandSender sender) {
        boolean current = sender.hasPermission(OpenPlugin.ADMIN);
        boolean legacy = sender.hasPermission(OpenPlugin.LEGACY_ADMIN);
        // OP 的默认授权由 Bukkit 处理，任一节点的显式拒绝优先。
        if (!current && sender.isPermissionSet(OpenPlugin.ADMIN)) return false;
        if (!legacy && sender.isPermissionSet(OpenPlugin.LEGACY_ADMIN)) return false;
        return current || legacy;
    }

    void open(Player player) {
        player.getScheduler().run(plugin, task -> {
            if (allowed(player)) {
                refresh(player, null, Kind.MODEL, 0, null);
            }
        }, null);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof Session session)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !allowed(player)
                || event.getClick() != ClickType.LEFT || session.busy) {
            return;
        }
        int slot = event.getRawSlot();
        Page page = session.page;
        int index = layout.content().indexOf(slot);
        if (index >= 0 && index < page.entries.size()) {
            refresh(player, session, page.kind, page.number, page.entries.get(index));
        } else if (slot == layout.models() || slot == layout.sounds()) {
            refresh(player, session, slot == layout.models() ? Kind.MODEL : Kind.SOUND, 0, null);
        } else if (slot == layout.previous() && page.number > 0) {
            refresh(player, session, page.kind, page.number - 1, null);
        } else if (slot == layout.next() && page.number < page.last) {
            refresh(player, session, page.kind, page.number + 1, null);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Session) {
            event.setCancelled(true);
        }
    }

    private void refresh(Player player, Session origin, Kind kind, int number, Entry change) {
        if (origin != null) {
            origin.busy = true;
        }
        // All permission checks and inventory access run on the player's scheduler.
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try {
                if (change != null) {
                    PackSettings.setDisabled(plugin, change.kind, change.id, !change.configuredDisabled);
                }
                Page page = readPage(kind, number);
                player.getScheduler().run(plugin, scheduled -> {
                    if (allowed(player) && (origin == null || player.getOpenInventory().getTopInventory() == origin.inventory)) {
                        render(player, page);
                        if (change != null) {
                            player.sendMessage(messages.component("packs.saved").color(NamedTextColor.GREEN));
                        }
                    }
                }, null);
            } catch (IOException | InvalidConfigurationException | RuntimeException error) {
                plugin.getLogger().warning("[资产] " + error);
                player.getScheduler().run(plugin, scheduled -> {
                    if (origin != null) {
                        origin.busy = false;
                    }
                    if (allowed(player)) {
                        player.sendMessage(messages.component("packs.error").color(NamedTextColor.RED));
                    }
                }, null);
            }
        });
    }

    private Page readPage(Kind kind, int requested) throws IOException, InvalidConfigurationException {
        Set<String> configured = PackSettings.disabled(PackSettings.load(plugin), kind);
        var runtime = plugin.getDataFolder().toPath().resolve(TLMContentContract.RUNTIME_DIR);
        Set<String> applied = PackSettings.applied(runtime, kind);
        List<String> ids = (kind == Kind.MODEL ? ModelAssetFilter.packIds(plugin, configured) : AssetsInstaller.soundPackIds())
                .stream().sorted().toList();
        int last = Math.max(0, (ids.size() - 1) / layout.content().size());
        int page = Math.min(requested, last);
        int start = page * layout.content().size();
        var entries = ids.subList(start, Math.min(ids.size(), start + layout.content().size())).stream()
                .map(id -> new Entry(kind, id, configured.contains(id), applied.contains(id)))
                .toList();
        return new Page(kind, page, last, entries);
    }

    private void render(Player player, Page page) {
        var title = messages.component("packs.title").append(Component.text(" · ")).append(label(page.kind));
        var session = new Session(page, title, layout.size());
        for (int i = 0; i < page.entries.size(); i++) {
            Entry entry = page.entries.get(i);
            boolean pending = entry.configuredDisabled != entry.appliedDisabled;
            String state = pending ? (entry.configuredDisabled ? "packs.disable-next" : "packs.enable-next")
                    : (entry.appliedDisabled ? "packs.disabled" : "packs.enabled");
            var lore = new ArrayList<Component>();
            lore.add(messages.component(state).color(pending ? NamedTextColor.YELLOW
                    : entry.appliedDisabled ? NamedTextColor.RED : NamedTextColor.GREEN));
            lore.add(messages.component("packs.toggle").color(NamedTextColor.GRAY));
            if (entry.kind == Kind.MODEL && "touhou_little_maid".equals(entry.id)) {
                lore.add(messages.component("packs.keep-reimu").color(NamedTextColor.GRAY));
            }
            Material icon = pending ? Material.CLOCK : entry.appliedDisabled ? Material.GRAY_DYE : Material.LIME_DYE;
            session.inventory.setItem(layout.content().get(i), item(icon, Component.text(entry.id), lore));
        }
        session.inventory.setItem(layout.models(), item(Material.ARMOR_STAND, label(Kind.MODEL), List.of()));
        session.inventory.setItem(layout.sounds(), item(Material.NOTE_BLOCK, label(Kind.SOUND), List.of()));
        if (page.number > 0) {
            session.inventory.setItem(layout.previous(), item(Material.ARROW, messages.component("packs.previous"), List.of()));
        }
        if (page.number < page.last) {
            session.inventory.setItem(layout.next(), item(Material.ARROW, messages.component("packs.next"), List.of()));
        }
        player.openInventory(session.inventory);
    }

    private Component label(Kind kind) {
        return messages.component(kind == Kind.MODEL ? "packs.model" : "packs.sound");
    }

    private static ItemStack item(Material material, Component name, List<Component> lore) {
        var item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.itemName(name);
        meta.lore(lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        item.setItemMeta(meta);
        return item;
    }
}
