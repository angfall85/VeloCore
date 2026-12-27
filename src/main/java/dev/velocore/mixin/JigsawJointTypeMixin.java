package dev.velocore.mixin;

import java.util.Optional;
import net.minecraft.world.level.block.entity.JigsawBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

/** Called for every pair of jigsaw blocks tried while villages, trial chambers and other structures are assembled. */
// Below the default priority: other mods' injectors may still target an overwritten method then.
@Mixin(value = JigsawBlockEntity.JointType.class, priority = 500)
abstract class JigsawJointTypeMixin {
    // Written once with equal content by any thread; array elements are immutable enum constants.
    @Unique private static volatile JigsawBlockEntity.JointType[] velocore$types;

    /**
     * @author Angfall
     * @reason The same first match in declaration order without a stream for every call.
     */
    @Overwrite
    public static Optional<JigsawBlockEntity.JointType> byName(String name) {
        JigsawBlockEntity.JointType[] types = velocore$types;
        if (types == null) velocore$types = types = JigsawBlockEntity.JointType.values();
        for (JigsawBlockEntity.JointType type : types) {
            if (type.getSerializedName().equals(name)) return Optional.of(type);
        }
        return Optional.empty();
    }
}
