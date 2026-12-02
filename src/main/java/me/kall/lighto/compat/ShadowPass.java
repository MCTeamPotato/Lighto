package me.kall.lighto.compat;

/**
 * Shadow-pass check without reflection.
 *
 * <p>{@link Integration#IRIS} is a plain boolean, so on an install without Emberlens/Iris the
 * short-circuit below never resolves {@link IrisShadowPass} and its {@code IrisApi} link.
 */
public final class ShadowPass {
    private static final boolean AVAILABLE = Integration.IRIS;

    private ShadowPass() {}

    public static boolean isRenderingShadowPass() {
        return AVAILABLE && IrisShadowPass.isRenderingShadowPass();
    }
}
