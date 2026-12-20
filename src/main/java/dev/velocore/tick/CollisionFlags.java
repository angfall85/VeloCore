package dev.velocore.tick;

/**
 * Wiring state for BlockCollisionsMixin, kept free of Minecraft references so the mixin plugin can set it while the
 * target class is being transformed. The constructor may defer entityShape only when the computeNext replacement
 * (the sole reader of entityShape) is confirmed wired into the final bytecode; otherwise vanilla behavior is kept.
 */
public final class CollisionFlags {
    private static volatile boolean deferEntityShape;

    private CollisionFlags() {}

    public static boolean deferEntityShape() {
        return deferEntityShape;
    }

    public static void setDeferEntityShape(boolean value) {
        deferEntityShape = value;
    }
}
