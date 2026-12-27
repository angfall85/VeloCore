package velocoretest;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Applies exactly one of the collision mixins, chosen by -Dvelocoretest.mode=level|getter|iterator. */
public final class ModeSelector implements IMixinConfigPlugin {
    public static final String MODE = System.getProperty("velocoretest.mode", "level");

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        return switch (mixin.substring(mixin.lastIndexOf('.') + 1)) {
            case "LevelOverrideMixin" -> MODE.equals("level");
            case "CollisionGetterReturnMixin" -> MODE.equals("getter");
            case "BlockCollisionsShapeMixin" -> MODE.equals("iterator");
            default -> true;
        };
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
