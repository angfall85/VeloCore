package dev.velocore;

import com.mojang.logging.LogUtils;
import dev.velocore.config.ModuleStatus;
import dev.velocore.config.VeloCoreConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.fml.loading.FMLEnvironment;

@Mod(VeloCore.MOD_ID)
public final class VeloCore {
    public static final String MOD_ID = "velocore";

    public VeloCore(ModContainer container) {
        LogUtils.getLogger().info("VeloCore {} loaded ({})", container.getModInfo().getVersion(), MOD_ID);
        // STARTUP config: loaded by NeoForge right here; the mixins were already selected from the same file.
        VeloCoreConfig.register(container);
        // Measurements stay off unless explicitly requested with -Dvelocore.metrics=true.
        if (FMLEnvironment.dist == Dist.CLIENT && Boolean.getBoolean("velocore.metrics")) {
            new ManualRecorder();
        }
        // Self-check of every selected mixin once all mods are loaded; its result is logged and shown on the settings screen.
        if (container.getEventBus() != null) {
            container.getEventBus().addListener(FMLLoadCompleteEvent.class, event -> ModuleStatus.selfCheck());
        }
    }
}
