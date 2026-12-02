package me.kall.lighto.compat;

import net.irisshaders.iris.api.v0.IrisApi;

/**
 * Direct Iris API link. This class is only touched when {@link Integration#IRIS} is true, so the
 * JVM never resolves {@link IrisApi} on an install that does not have Emberlens/Iris.
 */
final class IrisShadowPass {
    private IrisShadowPass() {}

    static boolean isRenderingShadowPass() {
        IrisApi api = IrisApi.getInstance();
        if (api == null) return false;

        try {
            return api.isRenderingShadowPass();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
