package dev.velocore.tick;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides whether a level's collision queries may skip {@code getBlockCollisions}. Vanilla noCollision and
 * noBlockCollision call it virtually, so a Level subclass, or a method another mod adds to Level, can change the
 * result; for such a class the vanilla code must run.
 */
public final class VanillaCollisions {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");

    /** Answered once per level class. */
    private static final ClassValue<Boolean> USES_DEFAULT = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return usesDefaultGetBlockCollisions(type);
        }
    };

    private VanillaCollisions() {}

    /** True if the fast paths give the vanilla result for this getter. */
    public static boolean direct(CollisionGetter getter) {
        return CollisionFlags.directQueries() && getter instanceof Level && USES_DEFAULT.get(getter.getClass());
    }

    /** True if a virtual getBlockCollisions call on this class reaches the default method of CollisionGetter. */
    public static boolean usesDefaultGetBlockCollisions(Class<?> type) {
        try {
            Class<?> owner = type.getMethod("getBlockCollisions", Entity.class, AABB.class).getDeclaringClass();
            if (owner == CollisionGetter.class) return true;
            LOG.info("[VeloCore] {} uses getBlockCollisions of {}: its collision queries run vanilla code", type.getName(), owner.getName());
        } catch (NoSuchMethodException | LinkageError e) {
            // For example a public method of the class refers to a mod that is not installed. Nothing is proven then.
            LOG.warn("[VeloCore] Could not inspect {}: its collision queries run vanilla code", type.getName(), e);
        }
        return false;
    }
}
