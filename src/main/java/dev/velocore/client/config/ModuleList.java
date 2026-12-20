package dev.velocore.client.config;

import com.google.common.collect.ImmutableList;
import dev.velocore.ModuleSelector;
import dev.velocore.config.ModuleStatus;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Style;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

/** Rows of the settings screen: a heading per configuration section and one row per module. */
public final class ModuleList extends ContainerObjectSelectionList<ModuleList.Entry> {
    private static final String KEY = VeloCoreConfigScreen.KEY;
    private static final int BUTTON_WIDTH = 64;
    private final VeloCoreConfigScreen screen;

    ModuleList(VeloCoreConfigScreen screen, Minecraft minecraft) {
        super(minecraft, screen.width, screen.layout.getContentHeight(), screen.layout.getHeaderHeight(), 24);
        this.screen = screen;
        for (String section : ModuleSelector.SECTIONS) {
            addEntry(new SectionEntry(Component.translatable("velocore.configuration.section." + section)));
            for (ModuleSelector.Module module : ModuleSelector.MODULES) {
                if (module.section().equals(section)) addEntry(new ModuleEntry(module));
            }
        }
    }

    @Override
    public int getRowWidth() {
        return Math.min(420, width - 36);
    }

    void refreshEntries() {
        for (Entry entry : children()) entry.refresh();
    }

    void syncButtons() {
        for (Entry entry : children()) {
            if (entry instanceof ModuleEntry row) row.button.setValue(screen.pending.get(row.module.name()));
        }
    }

    /** For tests: the row of a module. */
    public ModuleEntry row(String module) {
        for (Entry entry : children()) {
            if (entry instanceof ModuleEntry row && row.module.name().equals(module)) return row;
        }
        throw new IllegalArgumentException(module);
    }

    public int sectionCount() {
        return (int) children().stream().filter(SectionEntry.class::isInstance).count();
    }

    public int moduleCount() {
        return (int) children().stream().filter(ModuleEntry.class::isInstance).count();
    }

    ModuleStatus status(ModuleSelector.Module module) {
        for (ModuleStatus status : screen.statuses) {
            if (status.module() == module) return status;
        }
        throw new IllegalStateException(module.name());
    }

    /** Short state text shown in the row. */
    static Component stateText(ModuleStatus status, boolean compact) {
        if (status.restartPending()) {
            return Component.translatable(KEY + (status.selectedAfterRestart() ? "pending.on" : "pending.off")).withColor(Colors.YELLOW);
        }
        return currentText(status, compact);
    }

    static Component currentText(ModuleStatus status) {
        return currentText(status, false);
    }

    /** {@code compact} names a conflicting mod by its id instead of its display name, for rows too narrow for the name. */
    static Component currentText(ModuleStatus status, boolean compact) {
        return switch (status.state()) {
            case ACTIVE -> Component.translatable(KEY + "state.active").withColor(Colors.GREEN);
            case DISABLED_BY_USER -> Component.translatable(KEY + "state.disabled_by_user").withColor(Colors.GRAY);
            case DISABLED_BY_JVM -> Component.translatable(KEY + "state.disabled_by_jvm").withColor(Colors.GRAY);
            case AUTO_DISABLED -> Component.translatable(KEY + "state.auto_disabled",
                    compact && status.conflict() != null ? status.conflict() : modName(status.conflict())).withColor(Colors.GOLD);
            case FAILED -> Component.translatable(KEY + "state.failed").withColor(Colors.RED);
            case NOT_ON_THIS_SIDE -> Component.translatable(KEY + "state.not_on_this_side").withColor(Colors.GRAY);
            case UNVERIFIED -> Component.translatable(KEY + "state.unverified").withColor(Colors.YELLOW);
        };
    }

    /**
     * How a row shows its name and state: on one line when both fit, otherwise the state under the name (narrow GUI,
     * long translations or mod names). {@code truncated} means a text still had to be shortened (the tooltip has it all).
     */
    public record RowText(boolean twoLines, FormattedCharSequence name, FormattedCharSequence state, boolean truncated) {}

    /** Width for name and state: from the row's left edge to 8 px before the button. */
    public static int textWidth(int rowWidth) {
        return rowWidth - 4 - BUTTON_WIDTH - 8;
    }

    static RowText rowText(Font font, Component name, Component state, Component compact, int width) {
        int oneLine = width - font.width(name) - 8;
        if (font.width(state) <= oneLine) return new RowText(false, name.getVisualOrderText(), state.getVisualOrderText(), false);
        if (font.width(compact) <= oneLine) return new RowText(false, name.getVisualOrderText(), compact.getVisualOrderText(), false);
        Component text = font.width(state) <= width ? state : compact;
        boolean nameFits = font.width(name) <= width;
        boolean stateFits = font.width(text) <= width;
        return new RowText(true, nameFits ? name.getVisualOrderText() : shorten(font, name, width),
                stateFits ? text.getVisualOrderText() : shorten(font, text, width), !nameFits || !stateFits);
    }

    private static FormattedCharSequence shorten(Font font, Component text, int width) {
        return FormattedCharSequence.composite(font.split(text, Math.max(1, width - font.width("..."))).getFirst(),
                Component.literal("...").withColor(Colors.GRAY).getVisualOrderText());
    }

    public static String modName(String id) {
        if (id == null) return "?";
        var list = net.neoforged.fml.ModList.get();
        if (list == null) return id;
        return list.getModContainerById(id).map(c -> c.getModInfo().getDisplayName()).orElse(id);
    }

    /** Full explanation: description, actual state, what happens after a restart and technical details. */
    public static List<Component> tooltipLines(ModuleStatus status) {
        ModuleSelector.Module module = status.module();
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("velocore.configuration." + module.name()).withColor(Colors.WHITE));
        lines.add(Component.translatable("velocore.configuration." + module.name() + ".tooltip").withColor(Colors.GRAY));
        lines.add(Component.empty());
        lines.add(Component.translatable(KEY + "tooltip.now", currentText(status)));
        lines.add(Component.translatable(KEY + "tooltip.state." + status.state().name().toLowerCase(java.util.Locale.ROOT),
                modName(status.conflict())).withColor(Colors.GRAY));
        for (String failure : status.failures()) {
            lines.add(Component.translatable(KEY + "tooltip.failure", failure).withColor(Colors.RED));
        }
        if (status.restartPending()) {
            lines.add(Component.translatable(KEY + (status.selectedAfterRestart() ? "pending.on" : "pending.off")).withColor(Colors.YELLOW));
        }
        if (status.jvmOverride()) {
            lines.add(Component.translatable(KEY + "tooltip.jvm", module.name(), String.valueOf(status.appliedEnabled())).withColor(Colors.GOLD));
        }
        lines.add(Component.empty());
        lines.add(module.conflicts().isEmpty()
                ? Component.translatable(KEY + "tooltip.no_conflicts").withColor(Colors.DARK_GRAY)
                : Component.translatable(KEY + "tooltip.conflicts", String.join(", ", module.conflicts())).withColor(Colors.DARK_GRAY));
        lines.add(Component.translatable(KEY + "tooltip.mixins", String.join(", ", module.mixins())).withColor(Colors.DARK_GRAY));
        lines.add(Component.translatable(KEY + "tooltip.key", module.section() + "." + module.name()).withColor(Colors.DARK_GRAY));
        return lines;
    }

    public abstract static class Entry extends ContainerObjectSelectionList.Entry<Entry> {
        abstract void refresh();
    }

    /** Centered section heading, as in the vanilla controls screen. */
    public final class SectionEntry extends Entry {
        private final Component name;

        SectionEntry(Component name) {
            this.name = name.copy().setStyle(Style.EMPTY.withBold(true));
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int rowWidth, int rowHeight,
                           int mouseX, int mouseY, boolean hovering, float partialTick) {
            int textWidth = minecraft.font.width(name);
            graphics.drawString(minecraft.font, name, ModuleList.this.width / 2 - textWidth / 2, top + rowHeight - 9 - 4, 0xFFFFFF, false);
        }

        @Nullable
        @Override
        public ComponentPath nextFocusPath(FocusNavigationEvent event) {
            return null;
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return Collections.emptyList();
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return ImmutableList.of(new NarratableEntry() {
                @Override
                public NarrationPriority narrationPriority() {
                    return NarrationPriority.HOVERED;
                }

                @Override
                public void updateNarration(NarrationElementOutput output) {
                    output.add(NarratedElementType.TITLE, name);
                }
            });
        }

        @Override
        void refresh() {
        }
    }

    /** Module name, actual state and an on/off button. */
    public final class ModuleEntry extends Entry {
        final ModuleSelector.Module module;
        final CycleButton<Boolean> button;
        private final Component name;
        private Component state;
        private Component compactState;
        private Component tooltipText = Component.empty();
        private List<FormattedCharSequence> tooltip = List.of();
        private int tooltipWidth = -1;

        ModuleEntry(ModuleSelector.Module module) {
            this.module = module;
            this.name = Component.translatable("velocore.configuration." + module.name());
            this.button = CycleButton.onOffBuilder(screen.pending.get(module.name()))
                    .displayOnlyValue()
                    .create(0, 0, BUTTON_WIDTH, 20, name, (b, value) -> screen.changed(module.name(), value));
            this.button.active = screen.editable();
            refresh();
        }

        @Override
        void refresh() {
            ModuleStatus status = status(module);
            state = stateText(status, false);
            compactState = stateText(status, true);
            MutableComponent text = Component.empty();
            List<Component> lines = tooltipLines(status);
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) text.append(CommonComponents.NEW_LINE);
                text.append(lines.get(i));
            }
            // The button tooltip serves narration; the row draws the visible one after the button (see render), wider
            // than the 170 px of widget tooltips and kept inside the screen by the default positioner.
            button.setTooltip(Tooltip.create(text));
            tooltipText = text;
            tooltipWidth = -1;
        }

        private List<FormattedCharSequence> tooltip() {
            int width = Math.max(150, Math.min(320, screen.width - 32));
            if (width != tooltipWidth) {
                tooltip = minecraft.font.split(tooltipText, width);
                tooltipWidth = width;
            }
            return tooltip;
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int rowWidth, int rowHeight,
                           int mouseX, int mouseY, boolean hovering, float partialTick) {
            int buttonX = left + rowWidth - BUTTON_WIDTH - 4;
            button.setPosition(buttonX, top + (rowHeight - 20) / 2 - 2);
            button.render(graphics, mouseX, mouseY, partialTick);
            var font = minecraft.font;
            int textY = top + (rowHeight - 9) / 2 - 2;
            int stateRight = buttonX - 8;
            // Full mod name, else its id; the state moves under the name when one line is too narrow.
            RowText text = text(rowWidth);
            int nameY = text.twoLines() ? textY - 5 : textY;
            int stateY = text.twoLines() ? textY + 5 : textY;
            graphics.drawString(font, text.name(), left, nameY, 0xFFFFFF);
            graphics.drawString(font, text.state(), stateRight - font.width(text.state()), stateY, 0xFFFFFF);
            // Whole row (name, state and button) under the mouse, or the button focused from the keyboard.
            if (hovering || (button.isFocused() && minecraft.getLastInputType().isKeyboard())) {
                screen.setTooltipForNextRenderPass(tooltip());
            }
        }

        public CycleButton<Boolean> button() {
            return button;
        }

        public Component state() {
            return state;
        }

        /** The state with a conflicting mod named by its id, shown when the display name does not fit. */
        public Component compactState() {
            return compactState;
        }

        /** Name and state as this row draws them in a row of the given width. */
        public RowText text(int rowWidth) {
            return rowText(minecraft.font, name, state, compactState, textWidth(rowWidth));
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return ImmutableList.of(button);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return ImmutableList.of(button);
        }
    }
}
