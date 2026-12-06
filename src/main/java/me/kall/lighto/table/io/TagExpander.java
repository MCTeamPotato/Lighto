package me.kall.lighto.table.io;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Expands block tags into their bound blocks, with memoisation.
 */
public final class TagExpander {
    /** Memoised tag expansions; see {@link #tagBlocks(TagKey)}. */
    private static final Map<TagKey<Block>, List<Block>> TAG_CACHE = new ConcurrentHashMap<>();

    private TagExpander() {}

    /**
     * Expands a block tag through the current registry tag bindings.
     *
     * <p>Results are memoised: the color table expands the same tags on every publish, which
     * happens on every editor keystroke. An unbound tag is deliberately not cached, so a
     * {@code #tag} entry written before the client received the tag packet still resolves later.
     * Call {@link #invalidateTags()} whenever the registry tags are rebound.
     *
     * @param tag the tag
     * @return the tagged blocks, or an empty list when the tag is not bound yet
     */
    @SuppressWarnings("deprecation")
    public static @NotNull List<Block> tagBlocks(@NotNull TagKey<Block> tag) {
        List<Block> cached = TAG_CACHE.get(tag);
        if (cached != null) return cached;

        Optional<HolderSet.Named<Block>> named = BuiltInRegistries.BLOCK.getTag(tag);
        if (named.isEmpty()) return List.of();

        List<Block> blocks = new ArrayList<>();
        for (Holder<Block> holder : named.get()) {
            blocks.add(holder.value());
        }

        List<Block> result = List.copyOf(blocks);
        TAG_CACHE.put(tag, result);
        return result;
    }

    /**
     * Drops the memoised tag expansions. Must be called after the client binds new block tags
     * (login, datapack reload) and on every resource reload.
     */
    public static void invalidateTags() {
        TAG_CACHE.clear();
    }
}
