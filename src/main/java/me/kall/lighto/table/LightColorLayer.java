package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * One layer of the color table, as read from a single source (resource packs, or the config file).
 *
 * <p>An entry can be explicitly removed ({@code null} in JSON). Removal is tracked separately from
 * absence so a higher layer can mask a lower one.
 *
 * <p>Entries keyed by {@code #tag} are kept as tags instead of being expanded at read time: block
 * tags only exist after the client has received them from the server, so expanding during the
 * start-up resource reload would silently drop every tag entry. {@link ColorTableMerger#merge}
 * expands them.
 */
public final class LightColorLayer {
    private final EntryMap<Block> emitterBlocks = new EntryMap<>();
    private final EntryMap<Block> filterBlocks = new EntryMap<>();
    private final EntryMap<TagKey<Block>> emitterTagEntries = new EntryMap<>();
    private final EntryMap<TagKey<Block>> filterTagEntries = new EntryMap<>();

    private boolean replace;

    private EntryMap<Block> blocks(Role role) {
        return role == Role.EMITTER ? this.emitterBlocks : this.filterBlocks;
    }

    private EntryMap<TagKey<Block>> tags(Role role) {
        return role == Role.EMITTER ? this.emitterTagEntries : this.filterTagEntries;
    }

    public @NotNull Object2ObjectMap<Block, LightColorEntry> emitters() {
        return this.blocks(Role.EMITTER).entries();
    }

    public @NotNull Object2ObjectMap<Block, LightColorEntry> filters() {
        return this.blocks(Role.FILTER).entries();
    }

    public @NotNull ObjectSet<Block> removedEmitters() {
        return this.blocks(Role.EMITTER).removed();
    }

    public @NotNull ObjectSet<Block> removedFilters() {
        return this.blocks(Role.FILTER).removed();
    }

    public @NotNull Object2ObjectMap<TagKey<Block>, LightColorEntry> emitterTags() {
        return this.tags(Role.EMITTER).entries();
    }

    public @NotNull Object2ObjectMap<TagKey<Block>, LightColorEntry> filterTags() {
        return this.tags(Role.FILTER).entries();
    }

    public @NotNull ObjectSet<TagKey<Block>> removedEmitterTags() {
        return this.tags(Role.EMITTER).removed();
    }

    public @NotNull ObjectSet<TagKey<Block>> removedFilterTags() {
        return this.tags(Role.FILTER).removed();
    }

    public boolean replace() {
        return this.replace;
    }

    public void setReplace(boolean replace) {
        this.replace = replace;
    }

    public void putEmitter(@NotNull Block block, @NotNull LightColorEntry entry) {
        this.blocks(Role.EMITTER).put(block, entry);
    }

    public void putFilter(@NotNull Block block, @NotNull LightColorEntry entry) {
        this.blocks(Role.FILTER).put(block, entry);
    }

    public void removeEmitter(@NotNull Block block) {
        this.blocks(Role.EMITTER).remove(block);
    }

    public void removeFilter(@NotNull Block block) {
        this.blocks(Role.FILTER).remove(block);
    }

    /**
     * Drops this block from the layer without masking it, so a lower layer shows through again.
     */
    public void clearEmitter(@NotNull Block block) {
        this.blocks(Role.EMITTER).clearEntry(block);
    }

    /**
     * Drops this block from the layer without masking it, so a lower layer shows through again.
     */
    public void clearFilter(@NotNull Block block) {
        this.blocks(Role.FILTER).clearEntry(block);
    }

    /**
     * Stores a whole-tag emitter entry without expanding it.
     *
     * @param tag   the block tag
     * @param entry the color
     */
    public void putEmitterTag(@NotNull TagKey<Block> tag, @NotNull LightColorEntry entry) {
        this.tags(Role.EMITTER).put(tag, entry);
    }

    /**
     * Stores a whole-tag filter entry without expanding it.
     *
     * @param tag   the block tag
     * @param entry the color
     */
    public void putFilterTag(@NotNull TagKey<Block> tag, @NotNull LightColorEntry entry) {
        this.tags(Role.FILTER).put(tag, entry);
    }

    public void removeEmitterTag(@NotNull TagKey<Block> tag) {
        this.tags(Role.EMITTER).remove(tag);
    }

    public void removeFilterTag(@NotNull TagKey<Block> tag) {
        this.tags(Role.FILTER).remove(tag);
    }

    public void clear() {
        this.emitterBlocks.clear();
        this.filterBlocks.clear();
        this.emitterTagEntries.clear();
        this.filterTagEntries.clear();
        this.replace = false;
    }

    public boolean isEmpty() {
        return this.emitterBlocks.isEmpty() && this.filterBlocks.isEmpty()
                && this.emitterTagEntries.isEmpty() && this.filterTagEntries.isEmpty();
    }

    public @NotNull LightColorLayer copy() {
        LightColorLayer copy = new LightColorLayer();
        this.emitterBlocks.copyTo(copy.emitterBlocks);
        this.filterBlocks.copyTo(copy.filterBlocks);
        this.emitterTagEntries.copyTo(copy.emitterTagEntries);
        this.filterTagEntries.copyTo(copy.filterTagEntries);
        copy.replace = this.replace;
        return copy;
    }

    /**
     * Builds a {@link TagKey} from a tag id.
     *
     * @param id the tag id, with or without a leading {@code #}
     * @return the key, or {@code null} when the id is malformed
     */
    public static net.minecraft.tags.TagKey<Block> tagKey(@NotNull String id) {
        String value = id.startsWith("#") ? id.substring(1) : id;
        net.minecraft.resources.ResourceLocation location = net.minecraft.resources.ResourceLocation.tryParse(value);
        return location == null ? null : TagKey.create(Registries.BLOCK, location);
    }
}
