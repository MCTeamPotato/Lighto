package me.kall.lighto.client;

import me.kall.lighto.config.LightoSettings;
import me.kall.lighto.edit.LightColorEditSession;
import me.kall.lighto.table.LightColorTable;

/**
 * Wires the client runtime into the hooks the lower layers expose.
 *
 * <p>Registered from the mod constructor before the config loads, so the first
 * {@link LightoSettings#refresh()} already reaches {@link LightoRuntime#onEnabledChanged}.
 */
public final class ClientHooks {
    private ClientHooks() {}

    public static void register() {
        LightColorTable.addReloadedListener(LightoRuntime::onColorsReloaded);
        LightoSettings.addEnabledListener(LightoRuntime::onEnabledChanged);
        LightColorEditSession.setRefreshHook(BlockRefresher::refreshBlocks);
    }
}
