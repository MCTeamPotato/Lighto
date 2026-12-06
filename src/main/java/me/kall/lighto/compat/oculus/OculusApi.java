package me.kall.lighto.compat.oculus;

public interface OculusApi {
    default boolean shadowing() {
        return false;
    }
}
