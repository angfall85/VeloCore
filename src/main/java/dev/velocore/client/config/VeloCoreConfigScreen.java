package dev.velocore.client.config;

import dev.velocore.ModuleSelector;
import dev.velocore.config.EarlyConfig;
import dev.velocore.config.ModuleStatus;
import dev.velocore.config.VeloCoreConfig;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.network.chat.Style;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * VeloCore settings, opened from the mod list. Built from vanilla widgets in the layout of the vanilla controls
 * screen: one row per module with its name, its actual state and an on/off button. Changes are written to
 * {@code config/velocore-startup.toml} when the screen is closed and take effect after a game restart.
 */
public final class VeloCoreConfigScreen extends OptionsSubScreen {
    private static final Logger LOG = LoggerFactory.getLogger("VeloCore");
    static final String KEY = "velocore.screen.";
    private static final int HEADER_HEIGHT = 56;

    private final Function<Map<String, Boolean>, List<ModuleStatus>> statusSource;
    private final boolean editable;
    private final Map<String, Boolean> saved;
    final Map<String, Boolean> pending;
    List<ModuleStatus> statuses;
    private ModuleList moduleList;
    private MultiLineTextWidget notice;
    private Button resetButton;

    public VeloCoreConfigScreen(Screen parent) {
        this(parent, ModuleStatus::all);
    }

    /** {@code statusSource} maps the values to be saved to the status of every module; replaceable for tests. */
    public VeloCoreConfigScreen(Screen parent, Function<Map<String, Boolean>, List<ModuleStatus>> statusSource) {
        super(parent, Minecraft.getInstance().options, Component.translatable(KEY + "title"));
        this.statusSource = statusSource;
        this.editable = VeloCoreConfig.isLoaded();
        Map<String, Boolean> current = VeloCoreConfig.savedValues();
        if (current == null) {
            current = new LinkedHashMap<>();
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                current.put(module.name(), EarlyConfig.get().fileValue(module.name()));
            }
        }
        this.saved = Map.copyOf(current);
        this.pending = new LinkedHashMap<>(current);
        this.statuses = statusSource.apply(pending);
    }

    @Override
    protected void addTitle() {
        layout.setHeaderHeight(HEADER_HEIGHT);
        LinearLayout header = layout.addToHeader(LinearLayout.vertical().spacing(5));
        header.defaultCellSetting().alignHorizontallyCenter();
        header.addChild(new StringWidget(title, font));
        notice = header.addChild(new MultiLineTextWidget(Component.empty(), font).setMaxRows(3).setCentered(true));
        updateNotice();
    }

    @Override
    protected void addContents() {
        moduleList = layout.addToContents(new ModuleList(this, minecraft));
    }

    @Override
    protected void addOptions() {
    }

    @Override
    protected void addFooter() {
        LinearLayout footer = layout.addToFooter(LinearLayout.horizontal().spacing(8));
        resetButton = footer.addChild(Button.builder(Component.translatable(KEY + "reset"), button -> resetToRecommended())
                .tooltip(Tooltip.create(Component.translatable(KEY + "reset.tooltip")))
                .width(150).build());
        footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).width(150).build());
        updateReset();
    }

    @Override
    protected void repositionElements() {
        if (notice != null) notice.setMaxWidth(Math.max(120, width - 40));
        layout.arrangeElements();
        if (moduleList != null) moduleList.updateSize(width, layout);
    }

    public boolean editable() {
        return editable;
    }

    /** Called by a row when its button changes the value to be saved. */
    void changed(String module, boolean enabled) {
        pending.put(module, enabled);
        refresh();
    }

    private void resetToRecommended() {
        pending.putAll(VeloCoreConfig.recommended());
        moduleList.syncButtons();
        refresh();
    }

    private void refresh() {
        statuses = statusSource.apply(pending);
        moduleList.refreshEntries();
        updateNotice();
        updateReset();
        repositionElements();
    }

    private void updateReset() {
        if (resetButton != null) resetButton.active = editable && !pending.equals(VeloCoreConfig.recommended());
    }

    boolean restartPending() {
        for (ModuleStatus status : statuses) {
            if (status.restartPending()) return true;
        }
        return false;
    }

    /**
     * Header text, most important first and at most two messages so it fits in three rows: read-only or pending
     * restart, then problems found in the file; the general restart hint and the JVM hint only when there is room.
     */
    public Component noticeText() {
        List<Component> parts = new ArrayList<>();
        if (!editable) {
            parts.add(Component.translatable(KEY + "notice.read_only").withColor(Colors.RED));
        } else if (restartPending()) {
            parts.add(Component.translatable(KEY + "notice.restart_needed").withColor(Colors.YELLOW));
        }
        if (!EarlyConfig.get().issues().isEmpty()) {
            parts.add(Component.translatable(KEY + "notice.config_issues").withColor(Colors.GOLD));
        } else if (parts.isEmpty()) {
            parts.add(Component.translatable(KEY + "notice.restart_info").withColor(Colors.GRAY));
        }
        if (parts.size() < 2 && statuses.stream().anyMatch(ModuleStatus::jvmOverride)) {
            parts.add(Component.translatable(KEY + "notice.jvm").withColor(Colors.GRAY));
        }
        MutableComponent text = Component.empty();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) text.append(" ");
            text.append(parts.get(i));
        }
        return text;
    }

    /** Exact causes for the header tooltip: the NeoForge load error and every problem of the early read. */
    private Tooltip noticeTooltip() {
        List<String> lines = new ArrayList<>();
        if (VeloCoreConfig.loadError() != null) lines.add(VeloCoreConfig.loadError());
        lines.addAll(EarlyConfig.get().issues());
        if (lines.isEmpty()) return null;
        return Tooltip.create(Component.literal(String.join("\n", lines)).withColor(Colors.GRAY));
    }

    private void updateNotice() {
        if (notice != null) {
            notice.setMessage(noticeText());
            notice.setTooltip(noticeTooltip());
        }
    }

    @Override
    public void onClose() {
        if (editable && !pending.equals(saved)) {
            try {
                VeloCoreConfig.save(pending);
            } catch (RuntimeException e) {
                LOG.error("[VeloCore] Could not save {}", EarlyConfig.FILE_NAME, e);
                minecraft.setScreen(new AlertScreen(() -> minecraft.setScreen(this),
                        Component.translatable(KEY + "save_failed.title"),
                        Component.translatable(KEY + "save_failed.message", String.valueOf(e.getMessage())),
                        CommonComponents.GUI_BACK, true));
                return;
            }
            LOG.info("[VeloCore] Saved {}: {}", EarlyConfig.FILE_NAME, pending);
        }
        if (restartPending()) {
            minecraft.setScreen(restartScreen());
            return;
        }
        minecraft.setScreen(lastScreen);
    }

    /**
     * Tells the user that a restart is needed. Quitting is offered only outside a world, so that no save can be
     * interrupted; inside a world the user is asked to leave it and restart.
     */
    private Screen restartScreen() {
        Component title = Component.translatable(KEY + "restart.title");
        if (minecraft.level != null) {
            return new AlertScreen(() -> minecraft.setScreen(lastScreen), title,
                    Component.translatable(KEY + "restart.message_in_world"), CommonComponents.GUI_OK, true);
        }
        return new ConfirmScreen(quit -> {
            if (quit) {
                minecraft.stop();
            } else {
                minecraft.setScreen(lastScreen);
            }
        }, title, Component.translatable(KEY + "restart.message"), Component.translatable(KEY + "restart.quit"),
                Component.translatable(KEY + "restart.later"));
    }

    /** For tests: the list shown on screen. */
    public ModuleList moduleList() {
        return moduleList;
    }

    public Button resetButton() {
        return resetButton;
    }

    public Map<String, Boolean> pendingValues() {
        return Map.copyOf(pending);
    }

    public List<ModuleStatus> statuses() {
        return statuses;
    }
}
