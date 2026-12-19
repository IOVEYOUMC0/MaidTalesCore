package io.github.tlm.folia.api.edible;

/*
 * Contract for a block that maids may steal food from.
 *
 * CraftEngine blocks are registered by the plugin itself. Other plugins can
 * register additional blocks so maids treat them as edible. A registration is a
 * block type plus a predicate, so one block can expose several edible states
 * (for example a cake with a bites property).
 *
 * Register during your plugin's enable phase and unregister on disable.
 */
public interface EdibleBlock {

    /* Unique id; used to unregister and to log conflicts. */
    String id();

    /*
     * Whether the block at the context position can be eaten right now.
     *
     * Called from the region thread that owns the block. Keep it cheap: it may
     * run for every candidate block while searching.
     */
    boolean isEdible(EdibleBlockContext context);
}
