package io.github.tlm.folia.api.edible;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/*
 * Registry for edible block providers.
 *
 * The plugin registers its own CraftEngine blocks and vanilla defaults. External
 * plugins add their own entries here; a later registration with the same id
 * replaces the earlier one, so reloading a plugin does not pile up stale entries.
 *
 * Reading happens on region threads while searching for food, so lookups are
 * lock-free and the snapshot is rebuilt on every mutation.
 */
public final class EdibleBlockRegistry {

    private static final Map<String, EdibleBlock> PROVIDERS = new ConcurrentHashMap<>();
    private static volatile List<EdibleBlock> snapshot = List.of();

    private EdibleBlockRegistry() {
    }

    /* Register or replace a provider. Returns the previous entry with that id, if any. */
    public static EdibleBlock register(EdibleBlock provider) {
        if (provider == null || provider.id() == null || provider.id().isBlank()) {
            throw new IllegalArgumentException("edible block provider requires a non-blank id");
        }
        EdibleBlock previous = PROVIDERS.put(provider.id(), provider);
        rebuild();
        return previous;
    }

    /* Remove a provider by id. Returns the removed entry, or null when absent. */
    public static EdibleBlock unregister(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        EdibleBlock removed = PROVIDERS.remove(id);
        if (removed != null) {
            rebuild();
        }
        return removed;
    }

    /* Remove every provider whose id starts with the given prefix. */
    public static void unregisterByPrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return;
        }
        boolean changed = PROVIDERS.keySet().removeIf(key -> key.startsWith(prefix));
        if (changed) {
            rebuild();
        }
    }

    /* Current providers; safe to iterate from any thread. */
    public static Collection<EdibleBlock> providers() {
        return snapshot;
    }

    /* Whether any external provider is registered (used to short-circuit lookups). */
    public static boolean isEmpty() {
        return snapshot.isEmpty();
    }

    private static void rebuild() {
        snapshot = List.copyOf(new ArrayList<>(PROVIDERS.values()));
    }
}
