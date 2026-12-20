package dev.velocore.client;

import dev.velocore.VeloCore;
import dev.velocore.client.config.VeloCoreConfigScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Client entry point: the settings screen is reached through Mods → VeloCore → Config. */
@Mod(value = VeloCore.MOD_ID, dist = Dist.CLIENT)
public final class VeloCoreClient {
    public VeloCoreClient(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new VeloCoreConfigScreen(parent));
    }
}
