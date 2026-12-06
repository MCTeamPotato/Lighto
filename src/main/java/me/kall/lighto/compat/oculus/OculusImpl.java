package me.kall.lighto.compat.oculus;

import net.irisshaders.iris.api.v0.IrisApi;

public class OculusImpl implements OculusApi {
    public boolean shadowing() {
        return IrisApi.getInstance().isRenderingShadowPass();
    }
}
