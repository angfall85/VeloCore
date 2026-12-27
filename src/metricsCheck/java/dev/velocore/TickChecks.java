package dev.velocore;

import dev.velocore.tick.CollisionFlags;
import dev.velocore.tick.CollisionSupport;
import dev.velocore.tick.VanillaCollisions;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

public final class TickChecks {
    private abstract static class Inherits implements CollisionGetter {}

    private abstract static class Overrides implements CollisionGetter {
        @Override
        public Iterable<VoxelShape> getBlockCollisions(Entity entity, AABB box) {
            return List.of();
        }
    }

    private abstract static class InheritsOverride extends Overrides {}

    private interface OverridingInterface extends CollisionGetter {
        @Override
        default Iterable<VoxelShape> getBlockCollisions(Entity entity, AABB box) {
            return List.of();
        }
    }

    private abstract static class InheritsFromInterface extends Inherits implements OverridingInterface {}

    private static void expect(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static void checkCollisionOverrides() {
        expect(VanillaCollisions.usesDefaultGetBlockCollisions(ServerLevel.class), "ServerLevel uses the default");
        expect(VanillaCollisions.usesDefaultGetBlockCollisions(Level.class), "Level uses the default");
        expect(VanillaCollisions.usesDefaultGetBlockCollisions(Inherits.class), "a subclass without an override");
        expect(!VanillaCollisions.usesDefaultGetBlockCollisions(Overrides.class), "an override is noticed");
        expect(!VanillaCollisions.usesDefaultGetBlockCollisions(InheritsOverride.class), "an inherited override is noticed");
        expect(!VanillaCollisions.usesDefaultGetBlockCollisions(InheritsFromInterface.class), "an interface override is noticed");
        expect(!CollisionFlags.directQueries(), "no fast path before the self-check");
        CollisionFlags.verified(false, true);
        expect(!CollisionFlags.directQueries() && CollisionFlags.replaceIterator(), "foreign queries");
        CollisionFlags.verified(false, false);
        expect(CollisionFlags.directQueries() && CollisionFlags.replaceIterator(), "vanilla collisions");
        CollisionFlags.setDeferEntityShape(true);
        CollisionFlags.verified(true, false);
        expect(!CollisionFlags.directQueries() && !CollisionFlags.replaceIterator() && !CollisionFlags.deferEntityShape(), "foreign iterator");
    }

    /** target() calls handler() and creates a lambda; other() is not selected. */
    private static ClassNode classWith(String handlerMixin, String lambdaMixin, String otherMixin) {
        ClassNode node = new ClassNode();
        node.name = "test/Target";
        MethodNode target = new MethodNode(Opcodes.ACC_PUBLIC, "target", "()V", null, null);
        target.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name, "handler", "()V", false));
        target.instructions.add(new InvokeDynamicInsnNode("run", "()Ljava/lang/Runnable;", null,
                new Handle(Opcodes.H_INVOKESTATIC, node.name, "lambda", "()V", false)));
        node.methods.add(target);
        String[] mixins = {handlerMixin, lambdaMixin, otherMixin};
        String[] names = {"handler", "lambda", "other"};
        for (int i = 0; i < names.length; i++) {
            MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, names[i], "()V", null, null);
            if (mixins[i] != null) {
                AnnotationNode mark = new AnnotationNode("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
                mark.visit("mixin", mixins[i]);
                method.visibleAnnotations = new ArrayList<>(List.of(mark));
            }
            node.methods.add(method);
        }
        return node;
    }

    private static Set<String> foreign(String handler, String lambda, String other) {
        return ForeignCode.mixinsIn(classWith(handler, lambda, other), method -> method.name.equals("target"));
    }

    private static void checkForeignCode() {
        String own = "dev.velocore.mixin.BrainMixin", mod = "other.mod.Mixin";
        expect(foreign(null, null, null).isEmpty(), "original code");
        expect(foreign(own, null, null).isEmpty(), "own handler");
        expect(foreign(own, null, mod).isEmpty(), "unrelated foreign method");
        expect(foreign(mod, null, null).equals(Set.of(mod)), "foreign handler");
        expect(foreign(own, mod, null).equals(Set.of(mod)), "foreign code behind a lambda");
    }
    public static void main(String[] args) {
        var rng = new Random(2101202605L);
        int[] vals = new int[]{-30_000_000, -100, -1, 0, 1, 100, 30_000_000};
        for (int ax : vals) {
            for (int ay : new int[]{-64, 0, 64}) {
                for (int az : new int[]{-10, 0, 10}) {
                    BlockPos a = new BlockPos(ax, ay, az);
                    for (int bx : new int[]{ax - 1, ax, ax + 1}) {
                        for (int by : new int[]{ay - 1, ay, ay + 1}) {
                            for (int bz : new int[]{az - 1, az, az + 1}) {
                                BlockPos b = new BlockPos(bx, by, bz);
                                int expected = Integer.signum(a.compareTo(b));
                                int actual = Integer.signum(CollisionSupport.compareBlockPos(ax, ay, az, bx, by, bz));
                                if (expected != actual) {
                                    throw new AssertionError("compareBlockPos mismatch for " + a + " vs " + b);
                                }
                            }
                        }
                    }
                }
            }
        }
        for (int i = 0; i < 50_000; i++) {
            int ax = rng.nextInt(10000) - 5000;
            int ay = rng.nextInt(10000) - 5000;
            int az = rng.nextInt(10000) - 5000;
            int bx = rng.nextInt(10000) - 5000;
            int by = rng.nextInt(10000) - 5000;
            int bz = rng.nextInt(10000) - 5000;
            int expected = Integer.signum(new BlockPos(ax, ay, az).compareTo(new BlockPos(bx, by, bz)));
            int actual = Integer.signum(CollisionSupport.compareBlockPos(ax, ay, az, bx, by, bz));
            if (expected != actual) {
                throw new AssertionError("Random compareBlockPos mismatch");
            }
        }
        checkCollisionOverrides();
        checkForeignCode();
        System.out.println("VeloCore tick checks passed (compareBlockPos ordering, getBlockCollisions overrides, foreign mixin code)");
    }
}
