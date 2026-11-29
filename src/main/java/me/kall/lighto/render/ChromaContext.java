package me.kall.lighto.render;

import it.unimi.dsi.fastutil.ints.IntArrayList;

public final class ChromaContext {
    private static final ThreadLocal<int[]> QUAD = ThreadLocal.withInitial(() -> new int[]{Chroma.NEUTRAL});
    private static final ThreadLocal<IntArrayList> ENTITY = ThreadLocal.withInitial(IntArrayList::new);

    private ChromaContext() {}

    public static void pushQuad(int tint) {
        QUAD.get()[0] = tint;
    }

    public static void clearQuad() {
        QUAD.get()[0] = Chroma.NEUTRAL;
    }

    public static int quadTint() {
        return QUAD.get()[0];
    }

    public static void pushEntity(int tint) {
        ENTITY.get().add(tint);
    }

    public static void popEntity() {
        IntArrayList stack = ENTITY.get();
        if (!stack.isEmpty()) {
            stack.removeInt(stack.size() - 1);
        }
    }

    public static int entityTint() {
        IntArrayList stack = ENTITY.get();
        return stack.isEmpty() ? Chroma.NEUTRAL : stack.getInt(stack.size() - 1);
    }
}
