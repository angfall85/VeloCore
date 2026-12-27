package dev.velocore.mixin;

import dev.velocore.chunk.RuleIterator;
import java.util.Iterator;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Surface rules are built for one SurfaceRules.Context, whose mutable position they read, so only the thread that builds
 * the surface of that chunk evaluates them. A sequence cannot contain itself (its rules exist before it), so its iterator
 * is never needed twice at the same time. The rule type is not accessible here, so the vanilla loop stays as it is.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$SequenceRule")
abstract class SequenceRuleMixin {
    @Unique private RuleIterator velocore$iterator;

    @Redirect(method = "tryApply", require = 0, allow = 1,
            at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
    private Iterator<?> velocore$reuseIterator(List<?> rules) {
        RuleIterator iterator = this.velocore$iterator;
        if (iterator == null) this.velocore$iterator = iterator = new RuleIterator(rules);
        return iterator.restart();
    }
}
