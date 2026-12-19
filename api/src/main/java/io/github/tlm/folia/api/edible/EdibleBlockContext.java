package io.github.tlm.folia.api.edible;

/*
 * Read-only snapshot of a block being tested for edibility.
 *
 * Kept free of Bukkit/NMS types so the shared contract module stays dependency-free.
 * All values are captured on the region thread that owns the block before the
 * provider is called, so implementations only read plain data.
 */
public record EdibleBlockContext(String worldName, int x, int y, int z, String blockId) {

    /* Whether this block is a CraftEngine custom block. */
    public boolean isCraftEngine() {
        return this.blockId != null && !this.blockId.isBlank();
    }

    /* CraftEngine id, or empty string for vanilla blocks. */
    public String craftEngineId() {
        return this.blockId == null ? "" : this.blockId;
    }
}
