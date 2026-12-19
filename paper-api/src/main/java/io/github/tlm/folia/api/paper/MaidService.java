package io.github.tlm.folia.api.paper;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Paper service implemented by MaidTales. Load it from ServicesManager during enable.
 * Use your plugin instance as owner. Discard references when the provider is disabled.
 */
public interface MaidService {
    enum Menu { MAIN, BAUBLES, TASKS }

    Set<String> capabilities();

    default boolean hasCapability(String name) {
        return name != null && capabilities().contains(name.trim().toLowerCase(Locale.ROOT));
    }

    /** Returns empty for an untracked, retired or foreign-region entity. */
    Optional<MaidView> view(Entity entity);

    /**
     * Requests a built-in page for the nearby owner, on the region owning both entities.
     * True means the request was forwarded. The GUI rechecks access before opening.
     */
    boolean openMenu(Player viewer, Entity entity, Menu menu);

    /** Registers a subcommand and all its aliases atomically. Conflicts are rejected. */
    void registerCommand(Plugin owner, MaidCommand command);
    void unregisterCommand(Plugin owner, MaidCommand command);

    /** The key uses the registering plugin's namespace. */
    NamespacedKey registerWorkstation(Plugin owner, String id, WorkstationProvider provider);
    boolean unregisterWorkstation(Plugin owner, NamespacedKey key);
    List<NamespacedKey> workstationProviders();

    /** All station operations require ownership of the loaded block's region. */
    Optional<WorkstationProvider.State> workstationState(NamespacedKey key, Location location);

    /** Empty means unavailable. The caller debits only the accepted quantity on a real transfer. */
    OptionalInt insertAtWorkstation(NamespacedKey key, Location location, ItemStack offered, boolean simulate);

    /** A detached stack, at most the requested amount, or empty if nothing matched or the station is unavailable. */
    Optional<ItemStack> extractFromWorkstation(NamespacedKey key, Location location, ItemStack requested, boolean simulate);

    /** Removes this owner's commands and stations, including those registered via the legacy facade. */
    void unregisterAll(Plugin owner);
}
