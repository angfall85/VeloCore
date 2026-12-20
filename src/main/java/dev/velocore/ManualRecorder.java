package dev.velocore;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

/** One uninterrupted in-world session per client launch. No changes to the world or game options. */
final class ManualRecorder {
    private final Meter meter = new Meter();
    private Long startupMs;
    private long readyAt;
    private long start;
    private boolean done;

    ManualRecorder() {
        NeoForge.EVENT_BUS.addListener(this::frame);
    }

    private void frame(RenderFrameEvent.Post event) {
        if (done) return;
        Minecraft mc = Minecraft.getInstance();
        if (startupMs == null && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            startupMs = ManagementFactory.getRuntimeMXBean().getUptime();
        }
        if (mc.level == null || mc.player == null || mc.screen != null || mc.getOverlay() != null || mc.isPaused()) {
            if (start != 0) meter.cancel();
            readyAt = start = 0;
            return;
        }
        long now = System.nanoTime();
        if (readyAt == 0) readyAt = now;
        if (now - readyAt < 15_000_000_000L) return;
        if (start == 0) {
            meter.start(now);
            start = now;
            return;
        }
        meter.frame(now);
        if (now - start < 45_000_000_000L) return;
        done = true;
        try {
            var data = meter.finish();
            data.put("scenario", "manual");
            data.put("startupMs", startupMs);
            data.put("worldLoadMs", null);
            data.put("chunkRequests", null);
            var file = mc.gameDirectory.toPath().resolve("velocore").resolve(UUID.randomUUID() + ".json");
            Meter.write(file, data);
            LogUtils.getLogger().info("VeloCore metrics saved to {}", file);
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().error("Could not export VeloCore metrics", ex);
        }
    }
}
