package dev.totem.lumen.integration;

/** Scoped to one synchronous fluid face submission on its chunk-building thread. */
public final class LumiaFluidTagContext {
    public static final int NONE = 0;
    public static final int WATER = 1;
    public static final int OTHER = 2;
    private static final ThreadLocal<Integer> KIND = ThreadLocal.withInitial(() -> NONE);
    private static final ThreadLocal<Integer> TAG = ThreadLocal.withInitial(() -> 0);

    private LumiaFluidTagContext() {}

    public static int kind() { return KIND.get(); }
    public static int tag() { return TAG.get(); }
    public static void kind(int value) { if (value == NONE) KIND.remove(); else KIND.set(value); }
    public static void tag(int value) { if (value == 0) TAG.remove(); else TAG.set(value); }
}
