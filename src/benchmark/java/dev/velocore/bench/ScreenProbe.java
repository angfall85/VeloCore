package dev.velocore.bench;

import com.mojang.logging.LogUtils;
import dev.velocore.ModuleSelector;
import dev.velocore.VeloCore;
import dev.velocore.client.config.ModuleList;
import dev.velocore.client.config.VeloCoreConfigScreen;
import dev.velocore.config.EarlyConfig;
import dev.velocore.config.ModuleStatus;
import dev.velocore.config.VeloCoreConfig;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Drives the real settings screen from the title screen, frame by frame: opening through the mod list extension point,
 * rows and states, toggling, reset, saving with the restart prompt, the "Later" button, restoring the file, another GUI
 * scale and every module state. Screenshots go to screenshots/. Expected states come from -Dvelocore.expectStates.
 */
final class ScreenProbe {
    private final List<String> failures = new ArrayList<>();
    private final Map<String, Object> result = new LinkedHashMap<>();
    private final List<String> screenshots = new ArrayList<>();
    private final Map<String, String> expected = parseExpected(System.getProperty("velocore.expectStates", ""));
    private Screen parent;
    private VeloCoreConfigScreen screen;
    private int step;
    private int wait;
    private int originalScale;
    private String pendingShot;
    private Map<String, Boolean> original;
    private double[] savedMouse;

    /** Returns true once every step is done; the title screen is shown again. */
    boolean frame(Minecraft mc) {
        if (wait > 0) {
            wait--;
            return false;
        }
        try {
            // Screenshots are taken frames after the change, so the captured frame shows the new state.
            if (pendingShot != null) {
                Screenshot.grab(mc.gameDirectory, pendingShot, mc.getMainRenderTarget(), message -> {});
                screenshots.add(pendingShot);
                pendingShot = null;
            }
            if (step == 1 && !screen.editable()) {
                readOnly(mc);
                step = 20;
                wait = 3;
                return false;
            }
            switch (step) {
                case 0 -> open(mc);
                case 1 -> checkInitial(mc);
                case 2 -> toggle(mc);
                case 3 -> reset(mc);
                case 4 -> saveWithRestart(mc);
                case 5 -> later(mc);
                case 6 -> reopen(mc);
                case 7 -> restore(mc);
                case 8 -> restored(mc);
                case 9 -> guiScale(mc);
                case 10 -> guiScaleCheck(mc);
                case 11 -> guiScaleClose(mc);
                case 12 -> tooltipOpen(mc);
                case 13 -> tooltipHover(mc);
                case 14 -> shot(mc, "config-screen-tooltip");
                case 15 -> tooltipClose(mc);
                case 16 -> states(mc);
                case 17 -> statesCheck(mc);
                case 18 -> statesScroll(mc, 0.5);
                case 19 -> statesScroll(mc, 1.0);
                case 20 -> statesClose(mc);
                case 21 -> {
                    // Repeats itself (one phase per call) until every window size and GUI scale was checked.
                    if (!sweep(mc)) {
                        wait = 3;
                        return false;
                    }
                }
                default -> {
                    return true;
                }
            }
        } catch (RuntimeException | AssertionError e) {
            failures.add("step " + step + ": " + e);
            LogUtils.getLogger().error("VeloCore screen probe failed at step {}", step, e);
            mc.setScreen(parent);
            step = 99;
            return true;
        }
        step++;
        wait = 3;
        return false;
    }

    Map<String, Object> result() {
        result.put("screenshots", screenshots);
        result.put("failures", failures);
        result.put("guiSweep", sweepResults);
        result.put("ok", failures.isEmpty() && step >= 22);
        return result;
    }

    private void open(Minecraft mc) {
        parent = mc.screen;
        var container = ModList.get().getModContainerById(VeloCore.MOD_ID).orElseThrow();
        var factory = IConfigScreenFactory.getForMod(container.getModInfo())
                .orElseThrow(() -> new AssertionError("No IConfigScreenFactory: the Config button of the mod list would be disabled"));
        Screen created = factory.createScreen(container, parent);
        if (!(created instanceof VeloCoreConfigScreen config)) throw new AssertionError("Factory created " + created);
        screen = config;
        mc.setScreen(screen);
        result.put("openedFromModListFactory", true);
    }

    private void checkInitial(Minecraft mc) {
        require(mc.screen == screen, "screen not shown");
        ModuleList list = screen.moduleList();
        require(list.sectionCount() == 3, "sections " + list.sectionCount());
        require(list.moduleCount() == 11, "rows " + list.moduleCount());
        Map<String, String> rows = new LinkedHashMap<>();
        for (ModuleStatus status : screen.statuses()) {
            String name = status.module().name();
            String text = list.row(name).state().getString();
            rows.put(name, status.state().name() + " / " + text);
            require(!text.startsWith("velocore."), "untranslated state " + text);
            require(!I18n.get("velocore.configuration." + name).startsWith("velocore."), "untranslated name " + name);
            String want = expected.getOrDefault(name, defaultExpectation(status.module()));
            require(status.state().name().equals(want), name + " is " + status.state() + ", expected " + want);
            require(list.row(name).button().getValue() == status.savedEnabled(), name + " button differs from file");
            for (var line : ModuleList.tooltipLines(status)) {
                require(!line.getString().contains("velocore.screen") && !line.getString().contains("velocore.configuration"),
                        name + " tooltip has an untranslated key: " + line.getString());
            }
            require(!status.restartPending(), name + " shows a pending restart without changes");
        }
        result.put("rows", rows);
        original = Map.copyOf(screen.pendingValues());
        result.put("notice", screen.noticeText().getString());
        boolean issues = !EarlyConfig.get().issues().isEmpty();
        require(screen.noticeText().getString().contains(I18n.get(issues ? "velocore.screen.notice.config_issues" : "velocore.screen.notice.restart_info")), "notice: " + screen.noticeText().getString());
        require(!screen.resetButton().active || !screen.pendingValues().equals(VeloCoreConfig.recommended()), "reset state");
        result.put("layout", layout(mc, list));
        shot(mc, "config-screen");
    }

    private void toggle(Minecraft mc) {
        ModuleList list = screen.moduleList();
        String module = firstActive();
        result.put("toggleAndReset", module);
        list.row(module).button().onPress();
        ModuleStatus status = status(module);
        require(!screen.pendingValues().get(module), "toggle did not change the value");
        require(status.restartPending(), "toggle did not mark a restart");
        require(list.row(module).state().getString().equals(I18n.get("velocore.screen.pending.off")), "row text " + list.row(module).state().getString());
        require(screen.noticeText().getString().contains(I18n.get("velocore.screen.notice.restart_needed")), "restart notice missing");
        require(screen.resetButton().active, "reset inactive after a change");
        shot(mc, "config-screen-changed");
    }

    private void reset(Minecraft mc) {
        ModuleList list = screen.moduleList();
        String module = (String) result.get("toggleAndReset");
        screen.resetButton().onPress();
        require(screen.pendingValues().equals(VeloCoreConfig.recommended()), "reset did not restore recommended values");
        require(!screen.resetButton().active, "reset still active");
        require(list.row(module).button().getValue(), "button not reset");
        require(!status(module).restartPending(), "restart still pending after reset");
        // Back to the user's own values, so the probe leaves the file exactly as it found it.
        for (var entry : original.entrySet()) {
            var button = list.row(entry.getKey()).button();
            if (button.getValue() != entry.getValue()) button.onPress();
        }
        require(screen.pendingValues().equals(original), "could not return to the original values");
        for (ModuleStatus status : screen.statuses()) require(!status.restartPending(), status.module().name() + " pending after undo");
    }

    private void saveWithRestart(Minecraft mc) {
        String module = firstActive();
        screen.moduleList().row(module).button().onPress();
        screen.onClose();
        require(mc.screen instanceof ConfirmScreen, "no restart prompt after saving, got " + mc.screen);
        EarlyConfig.Snapshot disk = EarlyConfig.read(EarlyConfig.get().file(), null, key -> null);
        require(!disk.fileValue(module), module + " not saved to disk");
        require(Boolean.FALSE.equals(VeloCoreConfig.savedValues().get(module)), module + " not saved in NeoForge");
        result.put("savedOff", module);
        shot(mc, "config-restart");
    }

    private void later(Minecraft mc) {
        Button later = button(mc.screen, I18n.get("velocore.screen.restart.later"));
        require(button(mc.screen, I18n.get("velocore.screen.restart.quit")) != null, "quit button missing");
        require(later != null, "later button missing");
        later.onPress();
        require(mc.screen == parent, "later did not return to the mod list parent");
    }

    private void reopen(Minecraft mc) {
        screen = new VeloCoreConfigScreen(parent);
        mc.setScreen(screen);
        String module = (String) result.get("savedOff");
        ModuleStatus status = status(module);
        require(status.restartPending() && !status.savedEnabled() && status.state() == ModuleStatus.State.ACTIVE,
                "reopened screen does not show the pending change: " + status);
        require(screen.moduleList().row(module).state().getString().equals(I18n.get("velocore.screen.pending.off")), "pending text after reopen");
        require(screen.noticeText().getString().contains(I18n.get("velocore.screen.notice.restart_needed")), "restart notice after reopen");
        shot(mc, "config-screen-pending");
    }

    private void restore(Minecraft mc) {
        String module = (String) result.get("savedOff");
        screen.moduleList().row(module).button().onPress();
        require(!status(module).restartPending(), "restart still pending after switching back");
        screen.onClose();
    }

    private void restored(Minecraft mc) {
        require(mc.screen == parent, "closing without a net change must not ask for a restart, got " + mc.screen);
        String module = (String) result.get("savedOff");
        EarlyConfig.Snapshot disk = EarlyConfig.read(EarlyConfig.get().file(), null, key -> null);
        require(disk.fileValue(module), module + " not restored on disk");
        for (ModuleSelector.Module m : ModuleSelector.MODULES) {
            require(disk.fileValue(m.name()) == EarlyConfig.get().fileValue(m.name()), "file differs after restore: " + m.name());
        }
        result.put("restored", true);
    }

    private void guiScale(Minecraft mc) {
        originalScale = mc.options.guiScale().get();
        // The smallest text the user can choose: scale 1 (the window caps larger scales at 854x480).
        mc.options.guiScale().set(1);
        mc.resizeDisplay();
        screen = new VeloCoreConfigScreen(parent);
        mc.setScreen(screen);
    }

    private void guiScaleCheck(Minecraft mc) {
        result.put("layoutGuiScale1", layout(mc, screen.moduleList()));
        shot(mc, "config-screen-gui1");
    }

    private void guiScaleClose(Minecraft mc) {
        screen.onClose();
        require(mc.screen == parent, "closing without changes must return to the parent");
        mc.options.guiScale().set(originalScale);
        mc.resizeDisplay();
    }

    /** Renders every state with synthetic statuses: FAILED, AUTO_DISABLED, DISABLED_BY_JVM, DISABLED_BY_USER, UNVERIFIED. */
    private void states(Minecraft mc) {
        screen = new VeloCoreConfigScreen(parent, saved -> {
            List<ModuleStatus> real = ModuleStatus.all(saved);
            List<ModuleStatus> result = new ArrayList<>();
            for (ModuleStatus s : real) {
                String name = s.module().name();
                ModuleStatus.State state = switch (name) {
                    case "chunkPacking" -> ModuleStatus.State.FAILED;
                    case "brainTick" -> ModuleStatus.State.AUTO_DISABLED;
                    case "poiScan" -> ModuleStatus.State.DISABLED_BY_JVM;
                    case "skyColor" -> ModuleStatus.State.DISABLED_BY_USER;
                    case "modelVariants" -> ModuleStatus.State.UNVERIFIED;
                    default -> s.state();
                };
                boolean selected = state == ModuleStatus.State.ACTIVE || state == ModuleStatus.State.FAILED || state == ModuleStatus.State.UNVERIFIED;
                result.add(new ModuleStatus(s.module(), state, state == ModuleStatus.State.AUTO_DISABLED ? "lithium" : null,
                        state == ModuleStatus.State.FAILED ? List.of("PalettedContainerMixin.velocore$pack has no call site") : List.of(),
                        selected, s.savedEnabled(), state == ModuleStatus.State.DISABLED_BY_JVM, selected));
            }
            return result;
        });
        mc.setScreen(screen);
    }

    private void statesCheck(Minecraft mc) {
        ModuleList list = screen.moduleList();
        Map<String, String> texts = new LinkedHashMap<>();
        for (String name : List.of("chunkPacking", "brainTick", "poiScan", "skyColor", "modelVariants")) {
            texts.put(name, list.row(name).state().getString());
        }
        require(texts.get("chunkPacking").equals(I18n.get("velocore.screen.state.failed")), "FAILED text");
        require(texts.get("brainTick").equals(I18n.get("velocore.screen.state.auto_disabled", ModuleList.modName("lithium"))), "AUTO_DISABLED text " + texts.get("brainTick"));
        require(texts.get("poiScan").equals(I18n.get("velocore.screen.state.disabled_by_jvm")), "DISABLED_BY_JVM text");
        require(texts.get("skyColor").equals(I18n.get("velocore.screen.state.disabled_by_user")), "DISABLED_BY_USER text");
        require(texts.get("modelVariants").equals(I18n.get("velocore.screen.state.unverified")), "UNVERIFIED text");
        result.put("syntheticStates", texts);
        shot(mc, "config-screen-states");
    }

    private void tooltipOpen(Minecraft mc) {
        screen = new VeloCoreConfigScreen(parent);
        mc.setScreen(screen);
    }

    /** Moves the game's mouse position over the first toggle, so the next frames render its tooltip. */
    private void tooltipHover(Minecraft mc) {
        var button = screen.moduleList().row(ModuleSelector.MODULES.get(0).name()).button();
        double scaleX = (double) mc.getWindow().getScreenWidth() / mc.getWindow().getGuiScaledWidth();
        double scaleY = (double) mc.getWindow().getScreenHeight() / mc.getWindow().getGuiScaledHeight();
        savedMouse = new double[] {mc.mouseHandler.xpos(), mc.mouseHandler.ypos()};
        setMouse(mc, (button.getX() + button.getWidth() / 2.0) * scaleX, (button.getY() + button.getHeight() / 2.0) * scaleY);
        int lines = ModuleList.tooltipLines(screen.statuses().get(0)).size();
        require(lines >= 6, "tooltip too short: " + lines + " lines");
        result.put("tooltipLines", lines);
    }

    private void tooltipClose(Minecraft mc) {
        setMouse(mc, savedMouse[0], savedMouse[1]);
        screen.onClose();
        require(mc.screen == parent, "closing without changes must return to the parent");
    }

    private static void setMouse(Minecraft mc, double x, double y) {
        try {
            var xField = net.minecraft.client.MouseHandler.class.getDeclaredField("xpos");
            var yField = net.minecraft.client.MouseHandler.class.getDeclaredField("ypos");
            xField.setAccessible(true);
            yField.setAccessible(true);
            xField.setDouble(mc.mouseHandler, x);
            yField.setDouble(mc.mouseHandler, y);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("cannot move the mouse for the tooltip screenshot", e);
        }
    }

    /** NeoForge could not load the file (for example, locked by another program): view only, nothing is written. */
    private void readOnly(Minecraft mc) {
        result.put("readOnly", true);
        require(VeloCoreConfig.loadError() != null, "read-only screen without a load error");
        String notice = screen.noticeText().getString();
        result.put("notice", notice);
        require(notice.contains(I18n.get("velocore.screen.notice.read_only")), "read-only notice missing: " + notice);
        require(!screen.resetButton().active, "reset active in read-only mode");
        for (ModuleStatus status : screen.statuses()) {
            var button = screen.moduleList().row(status.module().name()).button();
            require(!button.active, status.module().name() + " toggle active in read-only mode");
            String want = expected.getOrDefault(status.module().name(), defaultExpectation(status.module()));
            require(status.state().name().equals(want), status.module().name() + " is " + status.state() + ", expected " + want);
        }
        result.put("layout", layout(mc, screen.moduleList()));
        shot(mc, "config-screen-read-only");
    }

    private void statesScroll(Minecraft mc, double fraction) {
        ModuleList list = screen.moduleList();
        list.setScrollAmount(list.getMaxScroll() * fraction);
        shot(mc, fraction < 1 ? "config-screen-states-middle" : "config-screen-states-bottom");
    }

    private void statesClose(Minecraft mc) {
        screen.onClose();
        require(mc.screen == parent, "closing the state preview must not save or prompt");
    }

    /** Window sizes (screen pixels) and GUI scale settings (0 = automatic) of the resolution sweep. */
    // 960x720 at scale 3 is the smallest GUI Minecraft allows (320x240).
    private static final int[][] SIZES = {{854, 480}, {960, 720}, {1024, 768}, {1280, 720}, {1920, 1080}};
    private static final int[] SCALES = {1, 2, 3, 4, 0};
    private final List<Map<String, Object>> sweepResults = new ArrayList<>();
    private int sweepIndex = -1;
    private int sweepPhase;
    private int sweepWait;
    private int sweepScale = -1;
    private String sweepPending;

    /**
     * One phase per call: resize the window, wait until the framebuffer has the new size (or the system refused it),
     * set the GUI scale, open the screen, check the geometry and take a screenshot, close. Returns true when done.
     */
    private boolean sweep(Minecraft mc) {
        if (sweepIndex < 0) {
            sweepScale = mc.options.guiScale().get();
            sweepIndex = 0;
            sweepPhase = 0;
        }
        if (sweepIndex >= SIZES.length * SCALES.length) {
            mc.options.guiScale().set(sweepScale);
            org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 854, 480);
            mc.resizeDisplay();
            return true;
        }
        int[] size = SIZES[sweepIndex / SCALES.length];
        int scale = SCALES[sweepIndex % SCALES.length];
        var window = mc.getWindow();
        switch (sweepPhase) {
            case 0 -> {
                if (window.getScreenWidth() != size[0] || window.getScreenHeight() != size[1]) {
                    org.lwjgl.glfw.GLFW.glfwSetWindowSize(window.getWindow(), size[0], size[1]);
                }
                sweepWait = 0;
                sweepPhase = 1;
            }
            case 1 -> {
                boolean reached = window.getScreenWidth() == size[0] && window.getScreenHeight() == size[1];
                if (!reached && ++sweepWait < 40) return false;
                mc.options.guiScale().set(scale);
                mc.resizeDisplay();
                screen = new VeloCoreConfigScreen(parent);
                mc.setScreen(screen);
                sweepPhase = 2;
            }
            case 2 -> {
                String name = "gui-" + size[0] + "x" + size[1] + "-scale" + (scale == 0 ? "auto" : scale);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("requested", size[0] + "x" + size[1]);
                entry.put("window", window.getScreenWidth() + "x" + window.getScreenHeight());
                entry.put("framebuffer", window.getWidth() + "x" + window.getHeight());
                entry.put("guiScaleSetting", scale);
                entry.put("guiScale", window.getGuiScale());
                entry.put("gui", screen.width + "x" + screen.height);
                entry.put("language", mc.getLanguageManager().getSelected());
                try {
                    require(mc.screen == screen, "screen not shown");
                    require(screen.width == window.getGuiScaledWidth() && screen.height == window.getGuiScaledHeight(),
                            "screen size differs from the scaled window");
                    entry.put("layout", layout(mc, screen.moduleList()));
                    entry.put("geometry", geometry(mc));
                    entry.put("ok", true);
                } catch (AssertionError e) {
                    entry.put("ok", false);
                    entry.put("failure", e.getMessage());
                    failures.add(name + ": " + e.getMessage());
                }
                sweepResults.add(entry);
                shot(mc, name);
                sweepPhase = 3;
            }
            case 3 -> {
                // The longest text a row can show: a change waiting for the restart, on an active module.
                String module = screen.editable() ? firstActiveOrNull() : null;
                if (module != null) {
                    screen.moduleList().row(module).button().onPress();
                    var text = screen.moduleList().row(module).text(screen.moduleList().getRowWidth());
                    require(status(module).restartPending(), module + " not pending after the toggle");
                    require(!text.truncated(), module + " pending text shortened at GUI width " + screen.width);
                    sweepResults.getLast().put("pendingRow", module + (text.twoLines() ? " (two lines)" : " (one line)"));
                    shot(mc, "gui-" + size[0] + "x" + size[1] + "-scale" + (scale == 0 ? "auto" : scale) + "-pending");
                    sweepPending = module;
                }
                sweepPhase = 4;
            }
            default -> {
                if (sweepPending != null) {
                    screen.moduleList().row(sweepPending).button().onPress();
                    require(!status(sweepPending).restartPending(), sweepPending + " still pending after switching back");
                    sweepPending = null;
                }
                screen.onClose();
                require(mc.screen == parent, "closing without changes must return to the parent");
                sweepIndex++;
                sweepPhase = 0;
            }
        }
        return false;
    }

    /** Every widget inside the screen, no two widgets overlapping, the whole notice shown, at least two rows visible. */
    private Map<String, Object> geometry(Minecraft mc) {
        List<net.minecraft.client.gui.components.AbstractWidget> widgets = new ArrayList<>();
        for (var child : screen.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget w && w.visible) widgets.add(w);
        }
        require(widgets.size() >= 5, "expected title, notice, list and two buttons, found " + widgets.size());
        for (var w : widgets) {
            require(w.getX() >= 0 && w.getY() >= 0 && w.getRight() <= screen.width && w.getBottom() <= screen.height,
                    describe(w) + " outside the " + screen.width + "x" + screen.height + " screen");
        }
        for (int i = 0; i < widgets.size(); i++) {
            for (int j = i + 1; j < widgets.size(); j++) {
                var a = widgets.get(i);
                var b = widgets.get(j);
                boolean overlap = a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom();
                require(!overlap, describe(a) + " overlaps " + describe(b));
            }
        }
        int noticeWidth = Math.max(120, screen.width - 40);
        int noticeLines = mc.font.split(screen.noticeText(), noticeWidth).size();
        require(noticeLines <= 3, "notice needs " + noticeLines + " lines, only 3 are shown");
        ModuleList list = screen.moduleList();
        int visibleRows = list.getHeight() / 24;
        require(visibleRows >= 2, "only " + visibleRows + " list rows visible");
        return Map.of("widgets", widgets.size(), "noticeLines", noticeLines, "listHeight", list.getHeight(), "visibleRows", visibleRows);
    }

    private static String describe(net.minecraft.client.gui.components.AbstractWidget w) {
        return w.getClass().getSimpleName() + "('" + w.getMessage().getString() + "' " + w.getX() + "," + w.getY() + " " + w.getWidth() + "x" + w.getHeight() + ")";
    }

    /**
     * Row geometry: every name, state and button must fit without truncation. A conflicting mod may be shown by its id
     * when its display name is too long (the row does that itself); rows that need the id are reported.
     */
    private Map<String, Object> layout(Minecraft mc, ModuleList list) {
        int rowWidth = list.getRowWidth();
        int textWidth = ModuleList.textWidth(rowWidth);
        int pending = Math.max(mc.font.width(I18n.get("velocore.screen.pending.off")), mc.font.width(I18n.get("velocore.screen.pending.on")));
        int worst = Integer.MAX_VALUE;
        List<String> compact = new ArrayList<>();
        List<String> twoLines = new ArrayList<>();
        for (ModuleStatus status : screen.statuses()) {
            String name = status.module().name();
            var row = list.row(name);
            ModuleList.RowText text = row.text(rowWidth);
            require(!text.truncated(), name + " row text shortened at GUI width " + screen.width);
            int nameWidth = mc.font.width(text.name());
            int stateWidth = mc.font.width(text.state());
            if (mc.font.width(row.state()) != stateWidth) compact.add(name);
            if (text.twoLines()) twoLines.add(name);
            int free = text.twoLines() ? textWidth - Math.max(nameWidth, stateWidth) : textWidth - nameWidth - 8 - stateWidth;
            // After a change the row shows a pending text; it must fit at least under the name.
            worst = Math.min(worst, Math.min(free, textWidth - Math.max(nameWidth, pending)));
        }
        require(worst >= 0, "row content does not fit: " + worst + " px");
        require(rowWidth <= screen.width, "row wider than screen");
        return Map.of("guiWidth", screen.width, "guiHeight", screen.height, "rowWidth", rowWidth, "minFreePixels", worst,
                "rowsWithModId", compact, "rowsOnTwoLines", twoLines);
    }

    private String firstActive() {
        String name = firstActiveOrNull();
        if (name == null) throw new AssertionError("no active module to toggle");
        return name;
    }

    /** The active module with the widest name, the worst case for a row; null if no module is active. */
    private String firstActiveOrNull() {
        String best = null;
        int widest = -1;
        for (ModuleStatus status : screen.statuses()) {
            if (status.state() != ModuleStatus.State.ACTIVE) continue;
            int width = Minecraft.getInstance().font.width(I18n.get("velocore.configuration." + status.module().name()));
            if (width > widest) {
                widest = width;
                best = status.module().name();
            }
        }
        return best;
    }

    private ModuleStatus status(String module) {
        for (ModuleStatus status : screen.statuses()) {
            if (status.module().name().equals(module)) return status;
        }
        throw new AssertionError(module);
    }

    private void shot(Minecraft mc, String name) {
        pendingShot = name + ".png";
    }

    private static Button button(Screen screen, String text) {
        for (var child : screen.children()) {
            if (child instanceof Button b && b.getMessage().getString().equals(text)) return b;
        }
        return null;
    }

    /** Independent of the screen: JVM switch, then installed conflicting mod (mod list), otherwise active. */
    private static String defaultExpectation(ModuleSelector.Module module) {
        String property = System.getProperty("velocore." + module.name());
        if ("false".equalsIgnoreCase(property)) return "DISABLED_BY_JVM";
        if (ModuleSelector.installedConflict(module) != null) return "AUTO_DISABLED";
        return "ACTIVE";
    }

    private static Map<String, String> parseExpected(String spec) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String part : spec.split(",")) {
            if (part.isBlank()) continue;
            String[] kv = part.split("=", 2);
            map.put(kv[0].trim(), kv[1].trim());
        }
        return map;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
