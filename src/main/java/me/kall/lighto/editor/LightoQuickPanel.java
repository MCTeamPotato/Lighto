package me.kall.lighto.editor;

import icyllis.modernui.core.Context;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.View;
import icyllis.modernui.widget.Button;
import icyllis.modernui.widget.Checkable;
import icyllis.modernui.widget.FrameLayout;
import icyllis.modernui.widget.LinearLayout;
import icyllis.modernui.widget.ScrollView;
import icyllis.modernui.widget.SeekBar;
import icyllis.modernui.widget.Switch;
import icyllis.modernui.widget.TextView;
import me.kall.lighto.color.ColorLightColors;
import me.kall.lighto.color.LightColorTable;
import me.kall.narutoui.mui.background.MuiBackground;
import me.kall.narutoui.mui.layout.MuiControls;
import me.kall.narutoui.mui.screen.MuiConfigScreen;
import me.kall.narutoui.mui.theme.MuiTheme;
import me.kall.narutoui.mui.util.MuiLocalization;
import me.kall.narutoui.mui.widget.MuiColorPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Floating quick color panel: change the color of the block under the crosshair without opening
 * the full editor.
 *
 * <p>The world stays visible (the screen does not pause and the background is transparent) and the
 * panel is pinned to the right edge so the crosshair area stays clear. All edits go through the
 * shared {@link LightColorEditSession}, so the panel and the full editor always agree.
 *
 * <p>Only loaded when NarutoUI is installed; {@code LightoClient} checks the mod list first.
 */
public final class LightoQuickPanel {
    private static final int PANEL_WIDTH_DP = 312;
    private static final int SPREAD_STEPS = 200;
    private static final int[] PRESETS = {
            0xFFFFFF, 0xFFE0B0, 0xFFB060, 0xFF6B4A,
            0x9FE8FF, 0x7FE0C0, 0xB48CFF, 0xFF7FA8
    };

    private LightoQuickPanel() {
    }

    /**
     * Opens the panel for one block.
     *
     * @param parent the previous screen, or {@code null}
     * @param block  the block to edit
     */
    public static void open(@Nullable Screen parent, @NotNull Block block) {
        LightColorEditSession session = LightColorEditSession.open();
        Minecraft minecraft = Minecraft.getInstance();

        Panel[] holder = new Panel[1];
        Screen screen = MuiConfigScreen.builder("lighto.quick.title")
                .singlePage()
                .pauseGame(false)
                .background(MuiBackground.transparent())
                .customPage("lighto.quick.title", context -> {
                    Panel panel = new Panel(context, session, block);
                    holder[0] = panel;
                    return panel.root;
                })
                .onCloseRequested(() -> {
                    session.flush();
                    return true;
                })
                .onDestroyed(fragment -> {
                    if (holder[0] != null) holder[0].detach();
                })
                .create(parent);

        // setScreen() touches the GL state, so it always goes through the render thread even when
        // the caller already is on it.
        minecraft.execute(() -> minecraft.setScreen(screen));
    }

    /**
     * One built panel. Kept as a small object so the session listener can refresh it and so the
     * screen can detach it on close.
     */
    private static final class Panel {
        private final FrameLayout root;
        private final LightColorEditSession session;
        private final Block block;
        private final MuiColorPicker picker;
        private final SeekBar spreadBar;
        private final TextView spreadValue;
        private final Switch filterSwitch;
        private final Button undo;
        private final Runnable listener = this::refresh;

        private boolean refreshing;

        private Panel(@NotNull Context context, @NotNull LightColorEditSession session, @NotNull Block block) {
            this.session = session;
            this.block = block;

            MuiTheme theme = MuiTheme.modern(context);
            LightColorRecord record = LightColorTable.describe(block);

            this.root = new FrameLayout(context);
            this.root.setClipChildren(false);

            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            int padding = MuiControls.dp(context, 14);
            panel.setPadding(padding, MuiControls.dp(context, 12), padding, MuiControls.dp(context, 12));
            panel.setBackground(rounded(context, MuiControls.alpha(theme.surface(), 0.96F), 14));

            FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                    MuiControls.dp(context, PANEL_WIDTH_DP), MuiControls.MATCH,
                    Gravity.END | Gravity.CENTER_VERTICAL);
            panelParams.setMargins(0, MuiControls.dp(context, 14), MuiControls.dp(context, 14), MuiControls.dp(context, 14));
            this.root.addView(panel, panelParams);

            panel.addView(MuiControls.heading(context, theme, block.getName().getString(), 14, theme.onSurface()), MuiControls.wrap());
            panel.addView(MuiControls.text(context, theme, ColorLightColors.idOf(block), 10, theme.onSurfaceVariant()), MuiControls.wrap());

            panel.addView(MuiControls.text(context, theme,
                    MuiLocalization.get("lighto.quick.emission", record.emission()), 10, theme.onSurfaceVariant()), MuiControls.wrap());

            ScrollView scroll = new ScrollView(context);
            scroll.setClipToPadding(false);
            panel.addView(scroll, new LinearLayout.LayoutParams(MuiControls.MATCH, 0, 1.0F));

            LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(body, new FrameLayout.LayoutParams(MuiControls.MATCH, MuiControls.WRAP));

            int initialArgb = 0xFF000000 | (record.hasEmitter() ? record.emitterRgb() : 0xFFFFFF);
            this.picker = new MuiColorPicker(context, theme, initialArgb)
                    .alpha(false)
                    .presets(PRESETS)
                    .recent(EditorState.recentColors())
                    .onChanged(argb -> this.session.setEmitterColor(this.block, argb & 0xFFFFFF), 50L)
                    // Swatch clicks report a commit only; without applying it here a preset would
                    // change the picker but not the light in the world.
                    .onCommitted(argb -> {
                        this.session.setEmitterColor(this.block, argb & 0xFFFFFF);
                        EditorState.addRecent(argb);
                    });
            body.addView(this.picker, MuiControls.fill());

            LinearLayout spreadHeader = new LinearLayout(context);
            spreadHeader.setOrientation(LinearLayout.HORIZONTAL);
            spreadHeader.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams spreadHeaderParams = MuiControls.fill();
            spreadHeaderParams.topMargin = MuiControls.dp(context, 12);
            body.addView(spreadHeader, spreadHeaderParams);
            spreadHeader.addView(MuiControls.text(context, theme, "lighto.quick.spread", 11, theme.onSurface()), MuiControls.weight());
            this.spreadValue = MuiControls.text(context, theme, formatSpread(record.spread()), 11, theme.onSurfaceVariant());
            spreadHeader.addView(this.spreadValue, MuiControls.wrap());

            this.spreadBar = MuiControls.slider(context, theme, SPREAD_STEPS, Math.round(record.spread() * 100.0F));
            this.spreadBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser || Panel.this.refreshing) return;
                    Panel.this.spreadValue.setText(formatSpread(progress / 100.0F));
                    if (!Panel.this.session.layer().emitters().containsKey(Panel.this.block)) {
                        Panel.this.session.setEmitterColor(Panel.this.block, Panel.this.picker.color() & 0xFFFFFF);
                    }
                    Panel.this.session.setSpread(Panel.this.block, progress / 100.0F);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
            body.addView(this.spreadBar, MuiControls.fill());
            body.addView(MuiControls.text(context, theme, "lighto.quick.spread.tooltip", 10, theme.onSurfaceVariant()), MuiControls.fill());

            LinearLayout filterRow = new LinearLayout(context);
            filterRow.setOrientation(LinearLayout.HORIZONTAL);
            filterRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams filterParams = MuiControls.fill();
            filterParams.topMargin = MuiControls.dp(context, 12);
            body.addView(filterRow, filterParams);
            filterRow.addView(MuiControls.text(context, theme, "lighto.quick.filter", 11, theme.onSurface()), MuiControls.weight());

            this.filterSwitch = MuiControls.switchControl(context, theme);
            this.filterSwitch.setChecked(record.hasFilter());
            this.filterSwitch.setOnCheckedChangeListener(new Checkable.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(View button, boolean checked) {
                    if (Panel.this.refreshing) return;
                    if (checked) {
                        Panel.this.session.enableFilter(Panel.this.block, Panel.this.picker.color() & 0xFFFFFF);
                    } else {
                        Panel.this.session.maskFilter(Panel.this.block);
                    }
                }
            });
            filterRow.addView(this.filterSwitch, MuiControls.wrap());
            body.addView(MuiControls.text(context, theme, "lighto.quick.filter.tooltip", 10, theme.onSurfaceVariant()), MuiControls.fill());

            LinearLayout buttons = new LinearLayout(context);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams buttonParams = MuiControls.fill();
            buttonParams.topMargin = MuiControls.dp(context, 12);
            panel.addView(buttons, buttonParams);

            this.undo = MuiControls.button(context, theme, "lighto.quick.undo", true, view -> this.session.undo());
            buttons.addView(this.undo, MuiControls.wrap());

            Button reset = MuiControls.button(context, theme, "lighto.quick.reset", true, view -> this.session.resetToDefault(this.block));
            LinearLayout.LayoutParams resetParams = MuiControls.wrap();
            resetParams.setMargins(MuiControls.dp(context, 6), 0, 0, 0);
            buttons.addView(reset, resetParams);

            Button full = MuiControls.button(context, theme, "lighto.quick.full_editor", false,
                    view -> LightColorEditor.open(Minecraft.getInstance().screen, this.block));
            LinearLayout.LayoutParams fullParams = MuiControls.wrap();
            fullParams.setMargins(MuiControls.dp(context, 6), 0, 0, 0);
            buttons.addView(full, fullParams);

            this.session.onChange(this.listener);
            this.refresh();
        }

        private void refresh() {
            this.refreshing = true;
            try {
                LightColorRecord record = LightColorTable.describe(this.block);
                this.picker.color(0xFF000000 | (record.hasEmitter() ? record.emitterRgb() : 0xFFFFFF));
                this.spreadBar.setProgress(Math.round(record.spread() * 100.0F));
                this.spreadValue.setText(formatSpread(record.spread()));
                this.filterSwitch.setChecked(record.hasFilter());
                this.undo.setEnabled(this.session.canUndo());
                this.undo.setAlpha(this.session.canUndo() ? 1.0F : 0.45F);
            } finally {
                this.refreshing = false;
            }
        }

        private void detach() {
            this.session.removeOnChange(this.listener);
        }
    }

    private static @NotNull ShapeDrawable rounded(@NotNull Context context, int color, int radiusDp) {
        ShapeDrawable drawable = new ShapeDrawable();
        drawable.setCornerRadius(MuiControls.dp(context, radiusDp));
        drawable.setColor(color);
        drawable.setStroke(Math.max(1, MuiControls.dp(context, 1)), 0x33FFFFFF);
        return drawable;
    }

    private static @NotNull String formatSpread(float spread) {
        return String.format(Locale.ROOT, "%.2f", spread);
    }
}
