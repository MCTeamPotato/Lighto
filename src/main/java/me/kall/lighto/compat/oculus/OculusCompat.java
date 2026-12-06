package me.kall.lighto.compat.oculus;

import me.kall.lighto.compat.Integration;

public final class OculusCompat {
    private static final OculusApi INSTANCE = Integration.OCULUS ? new OculusImpl() : new OculusApi() {};

    public static boolean shadowing() {
        return INSTANCE.shadowing();
    }
}
