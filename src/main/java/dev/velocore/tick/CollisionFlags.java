package dev.velocore.tick;

/**
 * Which blockCollision fast paths may run, kept free of Minecraft references so the mixin plugin can set them while the
 * target class is being transformed.
 *
 * <p>The fast paths replace vanilla code completely, so code another mod adds to it would never run. The self-check
 * (MixinAudit.verify, once all mods are loaded) therefore looks at the final bytecode and keeps vanilla code wherever
 * another mod's mixin takes part.
 */
public final class CollisionFlags {
    private static volatile boolean deferEntityShape;
    private static volatile boolean replaceIterator = true;
    private static volatile boolean directQueries;

    private CollisionFlags() {}

    /**
     * The BlockCollisions constructor may leave entityShape null only when the computeNext replacement (the sole
     * reader of entityShape) is confirmed wired into the final bytecode; otherwise vanilla behavior is kept.
     */
    public static boolean deferEntityShape() {
        return deferEntityShape;
    }

    public static void setDeferEntityShape(boolean value) {
        deferEntityShape = value;
    }

    /** False once the self-check found another mod's code in BlockCollisions: computeNext then runs vanilla code. */
    public static boolean replaceIterator() {
        return replaceIterator;
    }

    /**
     * True once the self-check confirmed that no other mod changes the collision queries of CollisionGetter or
     * BlockCollisions. Until then (no world is loaded yet) the queries run vanilla code.
     */
    public static boolean directQueries() {
        return directQueries;
    }

    /** Result of the self-check: another mod's code found in BlockCollisions, and in the CollisionGetter queries. */
    public static void verified(boolean foreignIterator, boolean foreignQueries) {
        if (foreignIterator) {
            // From here on every new iterator gets its entityShape, which the vanilla computeNext needs.
            deferEntityShape = false;
            replaceIterator = false;
        }
        directQueries = !foreignIterator && !foreignQueries;
    }
}
