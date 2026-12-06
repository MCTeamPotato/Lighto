package me.kall.lighto.ui.editor;

import org.jetbrains.annotations.NotNull;

/**
 * Visible filters.
 */
enum FilterKind {
    ALL("lighto.editor.filter.all"),
    CUSTOM("lighto.editor.filter.custom"),
    UNLIT("lighto.editor.filter.unlit"),
    FILTER("lighto.editor.filter.filter");

    private final String key;

    FilterKind(String key) {
        this.key = key;
    }

    @NotNull String label() {
        return this.key;
    }
}
