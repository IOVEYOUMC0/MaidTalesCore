package io.github.tlm.folia.api.paper;

import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/** Called only on the block's region. Return null for unrelated blocks. */
@FunctionalInterface
public interface WorkstationProvider {
    @Nullable Station find(Block block);

    enum State { READY, BUSY, BLOCKED }

    /**
     * Valid for a single operation. Simulation must not mutate state.
     * Check access and capacity again at commit, and report only actual transfers.
     */
    interface Station {
        State state();
        int insert(ItemStack offered, boolean simulate);
        @Nullable ItemStack extract(ItemStack requested, boolean simulate);
    }
}
