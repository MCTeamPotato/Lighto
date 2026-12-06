package me.kall.lighto.ui.editor;

import org.jetbrains.annotations.NotNull;

/**
 * Which role the picker edits.
 */
enum Role {
    EMITTER("lighto.editor.role.emitter"),
    FILTER("lighto.editor.role.filter");

    private final String key;

    Role(String key) {
        this.key = key;
    }

    @NotNull String label() {
        return this.key;
    }
}
