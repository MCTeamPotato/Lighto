package me.kall.lighto.table;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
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
 * start-up resource reload would silently drop every tag entry. {@link LightColorTable#merge}
 * expands them.
 */
public final class LightColorLayer {
    private final Object2ObjectMap<Block, LightColorEntry> emitters = new Object2ObjectOpenHashMap<>();
    private final Object2ObjectMap<Block, LightColorEntry> filters = new Object2ObjectOpenHashMap<>();
    private final ObjectOpenHashSet<Block> removedEmitters = new ObjectOpenHashSet<>();
    private final ObjectOpenHashSet<Block> removedFilters = new ObjectOpenHashSet<>();

    private final Object2ObjectMap<TagKey<Block>, LightColorEntry> emitterTags = new Object2ObjectOpenHashMap<>();
    private final Object2ObjectMap<TagKey<Block>, LightColorEntry> filterTags = new Object2ObjectOpenHashMap<>();
    private final ObjectOpenHashSet<TagKey<Block>> removedEmitterTags = new ObjectOpenHashSet<>();
    private final ObjectOpenHashSet<TagKey<Block>> removedFilterTags = new ObjectOpenHashSet<>();

    private boolean replace;

    public @NotNull Object2ObjectMap<Block, LightColorEntry> emitters() {
        return this.emitters;
    }

    public @NotNull Object2ObjectMap<Block, LightColorEntry> filters() {
        return this.filters;
    }

    public @NotNull ObjectSet<Block> removedEmitters() {
        return this.removedEmitters;
    }

    public @NotNull ObjectSet<Block> removedFilters() {
        return this.removedFilters;
    }

    public @NotNull Object2ObjectMap<TagKey<Block>, LightColorEntry> emitterTags() {
        return this.emitterTags;
    }

    public @NotNull Object2ObjectMap<TagKey<Block>, LightColorEntry> filterTags() {
        return this.filterTags;
    }

    public @NotNull ObjectSet<TagKey<Block>> removedEmitterTags() {
        return this.removedEmitterTags;
    }

    public @NotNull ObjectSet<TagKey<Block>> removedFilterTags() {
        return this.removedFilterTags;
    }

    public boolean replace() {
        return this.replace;
    }

    public void setReplace(boolean replace) {
        this.replace = replace;
    }

    public void putEmitter(@NotNull Block block, @NotNull LightColorEntry entry) {
        this.removedEmitters.remove(block);
        this.emitters.put(block, entry);
    }

    public void putFilter(@NotNull Block block, @NotNull LightColorEntry entry) {
        this.removedFilters.remove(block);
        this.filters.put(block, entry);
    }

    public void removeEmitter(@NotNull Block block) {
        this.emitters.remove(block);
        this.removedEmitters.add(block);
    }

    public void removeFilter(@NotNull Block block) {
        this.filters.remove(block);
        this.removedFilters.add(block);
    }

    /**
     * Drops this block from the layer without masking it, so a lower layer shows through again.
     */
    public void clearEmitter(@NotNull Block block) {
        this.emitters.remove(block);
        this.removedEmitters.remove(block);
    }

    /**
     * Drops this block from the layer without masking it, so a lower layer shows through again.
     */
    public void clearFilter(@NotNull Block block) {
        this.filters.remove(block);
        this.removedFilters.remove(block);
    }

    /**
     * Stores a whole-tag emitter entry without expanding it.
     *
     * @param tag   the block tag
     * @param entry the color
     */
    public void putEmitterTag(@NotNull TagKey<Block> tag, @NotNull LightColorEntry entry) {
        this.removedEmitterTags.remove(tag);
        this.emitterTags.put(tag, entry);
    }

    /**
     * Stores a whole-tag filter entry without expanding it.
     *
     * @param tag   the block tag
     * @param entry the color
     */
    public void putFilterTag(@NotNull TagKey<Block> tag, @NotNull LightColorEntry entry) {
        this.removedFilterTags.remove(tag);
        this.filterTags.put(tag, entry);
    }

    public void removeEmitterTag(@NotNull TagKey<Block> tag) {
        this.emitterTags.remove(tag);
        this.removedEmitterTags.add(tag);
    }

    public void removeFilterTag(@NotNull TagKey<Block> tag) {
        this.filterTags.remove(tag);
        this.removedFilterTags.add(tag);
    }

    public void clear() {
        this.emitters.clear();
        this.filters.clear();
        this.removedEmitters.clear();
        this.removedFilters.clear();
        this.emitterTags.clear();
        this.filterTags.clear();
        this.removedEmitterTags.clear();
        this.removedFilterTags.clear();
        this.replace = false;
    }

    public boolean isEmpty() {
        return this.emitters.isEmpty() && this.filters.isEmpty()
                && this.removedEmitters.isEmpty() && this.removedFilters.isEmpty()
                && this.emitterTags.isEmpty() && this.filterTags.isEmpty()
                && this.removedEmitterTags.isEmpty() && this.removedFilterTags.isEmpty();
    }

    public @NotNull LightColorLayer copy() {
        LightColorLayer copy = new LightColorLayer();
        copy.emitters.putAll(this.emitters);
        copy.filters.putAll(this.filters);
        copy.removedEmitters.addAll(this.removedEmitters);
        copy.removedFilters.addAll(this.removedFilters);
        copy.emitterTags.putAll(this.emitterTags);
        copy.filterTags.putAll(this.filterTags);
        copy.removedEmitterTags.addAll(this.removedEmitterTags);
        copy.removedFilterTags.addAll(this.removedFilterTags);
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
