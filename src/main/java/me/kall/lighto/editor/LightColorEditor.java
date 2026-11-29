package me.kall.lighto.editor;

import icyllis.modernui.core.Context;
import icyllis.modernui.graphics.drawable.ColorDrawable;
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
import me.kall.lighto.color.LightColorStore;
import me.kall.lighto.color.LightColorTable;
import me.kall.narutoui.mui.background.MuiBackground;
import me.kall.narutoui.mui.choice.MuiDropdown;
import me.kall.narutoui.mui.field.MuiTextField;
import me.kall.narutoui.mui.layout.MuiControls;
import me.kall.narutoui.mui.screen.MuiConfigScreen;
import me.kall.narutoui.mui.theme.MuiTheme;
import me.kall.narutoui.mui.util.MuiLocalization;
import me.kall.narutoui.mui.widget.MuiBadge;
import me.kall.narutoui.mui.widget.MuiChipGroup;
import me.kall.narutoui.mui.widget.MuiColorPicker;
import me.kall.narutoui.mui.widget.MuiLazyList;
import me.kall.narutoui.mui.widget.MuiMasterDetail;
import me.kall.narutoui.mui.widget.MuiSearchField;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The color table editor: a searchable master list on the left and a live detail panel on the right.
 *
 * <p>There is no draft copy and no apply/revert step. Every edit goes through
 * {@link LightColorEditSession}, reaches the world immediately and is saved one second after the
 * last change; closing the screen flushes the save. Because that makes mistakes permanent, undo/redo
 * and "discard this session" sit in the top bar.
 *
 * <p>Loaded only when NarutoUI is installed. The entry points check {@code ModList} first, and all
 * NarutoUI types are confined to this package.
 */
public final class LightColorEditor {
    private static final int[] PRESETS = {
            0xFFFFFF, 0xFFE0B0, 0xFFB060, 0xFF6B4A,
            0x9FE8FF, 0x7FE0C0, 0xB48CFF, 0xFF7FA8
    };
    private static final long CONFIRM_WINDOW_MS = 3000L;
    /** Height of the editor's top bar, in DP. */
    private static final int TOOLBAR_HEIGHT_DP = 56;

    private final LightColorEditSession session;
    private final Runnable sessionListener = this::onSessionChanged;
    private @Nullable Screen screen;

    private String query = "";
    private FilterKind filterKind = FilterKind.ALL;
    private String namespace = "*";
    private @Nullable Block selectedBlock;
    private Role role = Role.EMITTER;

    private @Nullable MuiLazyList<Entry> list;
    private @Nullable MuiChipGroup<FilterKind> filterChips;
    private @Nullable MuiMasterDetail split;
    private @Nullable LinearLayout detailHost;
    private @Nullable ScrollView detailScroll;
    private @Nullable MuiColorPicker picker;
    private @Nullable SeekBar spreadBar;
    private @Nullable LinearLayout spreadBlock;
    private @Nullable TextView spreadValue;
    private @Nullable TextView lightInfo;
    private @Nullable LightFalloffPreview preview;
    private @Nullable Switch filterSwitch;
    private @Nullable TextView status;
    private @Nullable Button undoButton;
    private @Nullable Button redoButton;

    private boolean dayPreview;

    private List<Entry> visible = List.of();
    private boolean refreshing;
    private @Nullable String confirmAction;
    private long confirmAt;

    private LightColorEditor(@Nullable Block selectedBlock) {
        this.session = LightColorEditSession.open();
        this.selectedBlock = selectedBlock;
    }

    /**
     * Builds the editor screen without showing it.
     *
     * @param parent the previous screen, or {@code null}
     * @return the screen
     */
    public static @NotNull Screen create(@Nullable Screen parent) {
        return create(parent, null);
    }

    /**
     * Builds the editor screen without showing it.
     *
     * @param parent the previous screen, or {@code null}
     * @param block  the block to select, or {@code null}
     * @return the screen
     */
    public static @NotNull Screen create(@Nullable Screen parent, @Nullable Block block) {
        return new LightColorEditor(block).build(parent);
    }

    public static void open(@Nullable Screen parent) {
        open(parent, null);
    }

    /**
     * Opens the editor. Safe to call from the Modern UI thread: Modern UI dispatches clicks on its
     * own thread and {@code Minecraft#setScreen} touches the GL state, so the switch is handed to
     * the render thread.
     *
     * @param parent the previous screen, or {@code null}
     * @param block  the block to select, or {@code null}
     */
    public static void open(@Nullable Screen parent, @Nullable Block block) {
        Screen screen = create(parent, block);
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> minecraft.setScreen(screen));
    }

    private @NotNull Screen build(@Nullable Screen parent) {
        this.session.onChange(this.sessionListener);

        Screen screen = MuiConfigScreen.builder("lighto.editor.title")
                .singlePage()
                .background(MuiBackground.transparent())
                .pauseGame(false)
                .contentWidth(0)
                .customPage("lighto.editor.title", this::buildRoot)
                .onCloseRequested(() -> {
                    this.session.flush();
                    this.session.removeOnChange(this.sessionListener);
                    return true;
                })
                .create(parent);
        this.screen = screen;
        return screen;
    }

    private @NotNull View buildRoot(@NotNull Context context) {
        MuiTheme theme = MuiTheme.modern(context);

        LinearLayout root = MuiControls.column(context);
        root.setBackground(new ColorDrawable(MuiControls.alpha(theme.surface(), 0.96F)));

        // The toolbar's height is fixed on purpose: the page is a weight-based column, so a
        // self-measuring scroll container here swallowed the whole page height and squeezed the
        // master/detail panes to zero, leaving only a centred toolbar on screen.
        root.addView(this.buildToolbar(context, theme),
                new LinearLayout.LayoutParams(MuiControls.MATCH, MuiControls.dp(context, TOOLBAR_HEIGHT_DP)));

        MuiMasterDetail split = new MuiMasterDetail(context, theme)
                .emptyDetail("lighto.editor.empty.selection");
        split.master(this.buildMaster(context, theme));
        this.split = split;

        this.detailHost = MuiControls.column(context);
        this.detailScroll = new ScrollView(context);
        this.detailScroll.setFillViewport(true);
        this.detailScroll.addView(this.detailHost, new FrameLayout.LayoutParams(MuiControls.MATCH, MuiControls.WRAP));
        split.detail(this.detailScroll);
        root.addView(split, new LinearLayout.LayoutParams(MuiControls.MATCH, 0, 1.0F));

        this.refreshMaster();
        if (this.selectedBlock != null) {
            this.select(this.selectedBlock);
        } else {
            split.clearDetail();
        }
        return root;
    }

    private @NotNull View buildToolbar(@NotNull Context context, @NotNull MuiTheme theme) {
        LinearLayout bar = MuiControls.row(context);
        bar.setPadding(MuiControls.dp(context, 12), MuiControls.dp(context, 8),
                MuiControls.dp(context, 12), MuiControls.dp(context, 8));
        bar.setBackground(new ColorDrawable(MuiControls.alpha(theme.surface(), 0.92F)));

        bar.addView(MuiControls.heading(context, theme, "lighto.editor.title", 14, theme.onSurface()), MuiControls.wrap());
        bar.addView(new View(context), MuiControls.weight());

        this.status = MuiControls.text(context, theme, "", 10, theme.onSurfaceVariant());
        bar.addView(this.status, MuiControls.wrap());

        this.undoButton = MuiControls.button(context, theme, "lighto.editor.action.undo", true, view -> this.session.undo());
        this.redoButton = MuiControls.button(context, theme, "lighto.editor.action.redo", true, view -> this.session.redo());
        bar.addView(this.undoButton, this.toolbarButtonParams(context, 0));
        bar.addView(this.redoButton, this.toolbarButtonParams(context, 6));

        Button export = MuiControls.button(context, theme, "lighto.editor.action.export", true, view -> this.exportPack());
        bar.addView(export, this.toolbarButtonParams(context, 6));

        Button resetAll = this.confirmButton(context, theme, "lighto.editor.action.reset_all", "lighto.editor.confirm.sure", () -> {
            this.session.resetAll();
            this.refreshMaster();
        });
        bar.addView(resetAll, this.toolbarButtonParams(context, 6));

        Button discard = this.confirmButton(context, theme, "lighto.editor.action.discard", "lighto.editor.confirm.sure", () -> {
            this.session.discard();
            this.refreshMaster();
            if (this.selectedBlock != null) this.select(this.selectedBlock);
        });
        bar.addView(discard, this.toolbarButtonParams(context, 6));

        Button done = MuiControls.button(context, theme, "lighto.editor.action.done", false,
                view -> this.closeScreen());
        bar.addView(done, this.toolbarButtonParams(context, 8));

        this.updateHistoryButtons();
        return bar;
    }

    private void closeScreen() {
        this.session.flush();
        this.session.removeOnChange(this.sessionListener);

        // The 完成 button fires on the Modern UI thread; setScreen() releases GL objects, so it has
        // to run on the render thread. The identity check keeps a late task from closing whatever
        // screen is showing by then.
        Minecraft minecraft = Minecraft.getInstance();
        Screen self = this.screen;
        minecraft.execute(() -> {
            if (self == null || minecraft.screen == self) minecraft.setScreen(null);
        });
    }

    private @NotNull LinearLayout.LayoutParams toolbarButtonParams(@NotNull Context context, int leftMarginDp) {
        LinearLayout.LayoutParams params = MuiControls.wrap();
        params.setMargins(MuiControls.dp(context, leftMarginDp), 0, 0, 0);
        return params;
    }

    private @NotNull View buildMaster(@NotNull Context context, @NotNull MuiTheme theme) {
        LinearLayout pane = MuiControls.column(context);
        pane.setPadding(MuiControls.dp(context, 10), MuiControls.dp(context, 10),
                MuiControls.dp(context, 10), MuiControls.dp(context, 10));

        MuiSearchField search = new MuiSearchField(context, theme, "lighto.editor.search")
                .onQuery(value -> {
                    this.query = value;
                    this.refreshMaster();
                });
        search.query(this.query);
        pane.addView(search, MuiControls.fill());

        MuiChipGroup<FilterKind> chips = new MuiChipGroup<FilterKind>(context, theme)
                .options(List.of(FilterKind.values()), kind -> kind.label())
                .selected(this.filterKind)
                .onChanged(selection -> {
                    this.filterKind = selection.isEmpty() ? FilterKind.ALL : selection.iterator().next();
                    this.refreshMaster();
                });
        this.filterChips = chips;
        LinearLayout.LayoutParams chipParams = MuiControls.fill();
        chipParams.topMargin = MuiControls.dp(context, 8);
        pane.addView(chips, chipParams);

        LinearLayout tools = MuiControls.row(context);
        LinearLayout.LayoutParams toolParams = MuiControls.fill();
        toolParams.topMargin = MuiControls.dp(context, 8);
        pane.addView(tools, toolParams);

        List<String> namespaces = this.namespaces();
        List<CharSequence> namespaceLabels = new ArrayList<>();
        for (String value : namespaces) {
            namespaceLabels.add(value.equals("*") ? MuiLocalization.resolve("lighto.editor.filter.all") : value);
        }

        MuiDropdown<String> namespacesDropdown = MuiDropdown.of(context, theme, namespaces, namespaceLabels)
                .selected(this.namespace)
                .onSelected(value -> {
                    this.namespace = value == null ? "*" : value;
                    this.refreshMaster();
                });
        tools.addView(namespacesDropdown, new LinearLayout.LayoutParams(0, MuiControls.WRAP, 1.0F));

        Button held = MuiControls.button(context, theme, "lighto.editor.add.held", true, view -> this.addHeld());
        tools.addView(held, this.toolbarButtonParams(context, 6));

        Button targeted = MuiControls.button(context, theme, "lighto.editor.add.crosshair", true, view -> this.addTargeted());
        tools.addView(targeted, this.toolbarButtonParams(context, 6));

        LinearLayout idRow = MuiControls.row(context);
        LinearLayout.LayoutParams idRowParams = MuiControls.fill();
        idRowParams.topMargin = MuiControls.dp(context, 6);
        pane.addView(idRow, idRowParams);

        MuiTextField idField = MuiTextField.create(context, theme, "").hint("lighto.editor.add.id_hint");
        idRow.addView(idField, new LinearLayout.LayoutParams(0, MuiControls.WRAP, 1.0F));

        Button addById = MuiControls.button(context, theme, "lighto.editor.add.id", true, view -> this.addById(idField.text()));
        idRow.addView(addById, this.toolbarButtonParams(context, 6));

        Button fill = MuiControls.button(context, theme, "lighto.editor.action.fill_uncolored", true,
                view -> this.fillUncolored());
        LinearLayout.LayoutParams fillParams = MuiControls.fill();
        fillParams.topMargin = MuiControls.dp(context, 6);
        pane.addView(fill, fillParams);

        MuiLazyList<Entry> list = new MuiLazyList<Entry>(context, theme)
                .rowFactory(ctx -> new RowView(ctx, theme))
                .rowBinder((row, entry, selected) -> {
                    RowView view = (RowView) row;
                    view.bind(entry.record, selected, theme);
                })
                .onRowClicked(entry -> this.select(entry.block));
        this.list = list;

        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(MuiControls.MATCH, 0, 1.0F);
        listParams.topMargin = MuiControls.dp(context, 8);
        pane.addView(list, listParams);
        return pane;
    }

    private void refreshMaster() {
        List<LightColorRecord> records = LightColorTable.describeAll();
        List<Entry> entries = new ArrayList<>();
        for (LightColorRecord record : records) {
            if (this.matches(record)) entries.add(new Entry(record.block(), record));
        }
        this.visible = entries;

        MuiLazyList<Entry> list = this.list;
        if (list != null) {
            list.items(entries);
            Entry selected = this.entryOf(this.selectedBlock);
            list.selected(selected);
        }
    }

    private boolean matches(@NotNull LightColorRecord record) {
        if (!this.namespace.equals("*") && !ColorLightColors.idOf(record.block()).startsWith(this.namespace + ":")) {
            return false;
        }

        String lower = this.query.toLowerCase(Locale.ROOT);
        if (!lower.isEmpty()) {
            String id = ColorLightColors.idOf(record.block()).toLowerCase(Locale.ROOT);
            String name = record.block().getName().getString().toLowerCase(Locale.ROOT);
            if (!id.contains(lower) && !name.contains(lower)) return false;
        }

        return switch (this.filterKind) {
            case ALL -> true;
            case CUSTOM -> record.state() == LightColorRecord.State.MODIFIED
                    || record.state() == LightColorRecord.State.ADDED
                    || record.state() == LightColorRecord.State.MASKED;
            case UNLIT -> record.lit() && !record.hasEmitter();
            case FILTER -> record.hasFilter();
        };
    }

    private @NotNull List<String> namespaces() {
        Set<String> namespaces = new LinkedHashSet<>();
        namespaces.add("*");
        for (LightColorRecord record : LightColorTable.describeAll()) {
            String id = ColorLightColors.idOf(record.block());
            int split = id.indexOf(':');
            namespaces.add(split < 0 ? id : id.substring(0, split));
        }
        return new ArrayList<>(namespaces);
    }

    private void select(@NotNull Block block) {
        this.selectedBlock = block;
        LightColorRecord record = LightColorTable.describe(block);

        LinearLayout host = this.detailHost;
        MuiMasterDetail split = this.split;
        ScrollView scroll = this.detailScroll;
        if (host == null || split == null || scroll == null) return;

        host.removeAllViews();
        this.buildDetail(host, record);
        split.showDetail(scroll);
        scroll.scrollTo(0, 0);

        Entry entry = this.entryOf(block);
        MuiLazyList<Entry> list = this.list;
        if (entry != null && list != null) {
            entry.record = record;
            list.selected(entry);
            list.refreshRow(entry);
        }
    }

    private void buildDetail(@NotNull LinearLayout host, @NotNull LightColorRecord record) {
        Context context = host.getContext();
        MuiTheme theme = MuiTheme.modern(context);
        int padding = MuiControls.dp(context, 14);
        host.setPadding(padding, padding, padding, padding);

        LinearLayout header = MuiControls.row(context);
        host.addView(header, MuiControls.fill());

        BlockIconView icon = new BlockIconView(context);
        icon.setBlock(record.block());
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(MuiControls.dp(context, 34), MuiControls.dp(context, 34));
        iconParams.setMargins(0, 0, MuiControls.dp(context, 10), 0);
        header.addView(icon, iconParams);

        LinearLayout titles = MuiControls.column(context);
        header.addView(titles, new LinearLayout.LayoutParams(0, MuiControls.WRAP, 1.0F));
        titles.addView(MuiControls.heading(context, theme, record.block().getName().getString(), 15, theme.onSurface()), MuiControls.wrap());
        titles.addView(MuiControls.text(context, theme, ColorLightColors.idOf(record.block()), 10, theme.onSurfaceVariant()), MuiControls.wrap());

        this.lightInfo = MuiControls.text(context, theme, "", 10, theme.onSurfaceVariant());
        LinearLayout.LayoutParams infoParams = MuiControls.wrap();
        infoParams.topMargin = MuiControls.dp(context, 4);
        host.addView(this.lightInfo, infoParams);
        this.updateLightInfo(record);

        if (record.emission() > 0 && record.emission() <= 3) {
            host.addView(MuiControls.text(context, theme,
                    MuiLocalization.get("lighto.editor.low_emission", record.emission()), 10, theme.onSurfaceVariant()),
                    this.blockParams(context, 2));
        }

        if (!record.editable()) {
            host.addView(MuiControls.text(context, theme, "lighto.editor.api_locked", 11, theme.error()), this.blockParams(context, 8));
        }

        MuiChipGroup<Role> roleChips = new MuiChipGroup<Role>(context, theme)
                .options(List.of(Role.values()), value -> value.label())
                .selected(this.role)
                .onChanged(selection -> {
                    this.role = selection.isEmpty() ? Role.EMITTER : selection.iterator().next();
                    if (this.spreadBlock != null) {
                        this.spreadBlock.setVisibility(this.role == Role.FILTER ? View.GONE : View.VISIBLE);
                    }
                    this.refreshPickerForRole();
                });
        host.addView(roleChips, this.blockParams(context, 10));

        this.picker = new MuiColorPicker(context, theme, 0xFF000000 | this.roleColor(record))
                .alpha(false)
                .presets(PRESETS)
                .recent(EditorState.recentColors())
                .onChanged(argb -> {
                    if (!record.editable()) return;
                    this.applyRoleColor(argb & 0xFFFFFF);
                }, 40L)
                // A preset or recent swatch click only reports a commit, never a live change, so
                // the colour has to be applied here or clicking a swatch would do nothing to the
                // world while dragging the wheel does.
                .onCommitted(argb -> {
                    if (record.editable()) this.applyRoleColor(argb & 0xFFFFFF);
                    EditorState.addRecent(argb);
                });
        host.addView(this.picker, MuiControls.fill());

        LinearLayout spreadBlock = MuiControls.column(context);
        this.spreadBlock = spreadBlock;
        spreadBlock.setVisibility(this.role == Role.FILTER ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams spreadParams = MuiControls.fill();
        spreadParams.topMargin = MuiControls.dp(context, 10);
        host.addView(spreadBlock, spreadParams);

        LinearLayout spreadHeader = MuiControls.row(context);
        spreadBlock.addView(spreadHeader, MuiControls.fill());
        spreadHeader.addView(MuiControls.text(context, theme, "lighto.editor.spread", 11, theme.onSurface()), MuiControls.weight());
        this.spreadValue = MuiControls.text(context, theme, "1.00", 11, theme.onSurfaceVariant());
        spreadHeader.addView(this.spreadValue, MuiControls.wrap());

        this.spreadBar = MuiControls.slider(context, theme, 200, Math.round(record.spread() * 100.0F));
        this.spreadBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || refreshing) return;
                if (spreadValue != null) spreadValue.setText(String.format(Locale.ROOT, "%.2f", progress / 100.0F));
                LightColorEditor.this.session.setSpread(record.block(), progress / 100.0F);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        spreadBlock.addView(this.spreadBar, MuiControls.fill());
        spreadBlock.addView(MuiControls.text(context, theme, "lighto.editor.spread.tooltip", 10, theme.onSurfaceVariant()), MuiControls.fill());

        this.preview = new LightFalloffPreview(context);
        this.preview.day(this.dayPreview);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(MuiControls.MATCH, MuiControls.dp(context, 20));
        previewParams.topMargin = MuiControls.dp(context, 8);
        spreadBlock.addView(this.preview, previewParams);

        LinearLayout dayRow = MuiControls.row(context);
        LinearLayout.LayoutParams dayParams = MuiControls.fill();
        dayParams.topMargin = MuiControls.dp(context, 4);
        spreadBlock.addView(dayRow, dayParams);
        dayRow.addView(MuiControls.text(context, theme, "lighto.editor.preview_day", 10, theme.onSurfaceVariant()), MuiControls.weight());

        Switch daySwitch = MuiControls.switchControl(context, theme);
        daySwitch.setChecked(this.dayPreview);
        daySwitch.setOnCheckedChangeListener(new Checkable.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(View button, boolean checked) {
                LightColorEditor.this.dayPreview = checked;
                if (LightColorEditor.this.preview != null) LightColorEditor.this.preview.day(checked);
            }
        });
        dayRow.addView(daySwitch, MuiControls.wrap());

        LinearLayout filterRow = MuiControls.row(context);
        LinearLayout.LayoutParams filterParams = MuiControls.fill();
        filterParams.topMargin = MuiControls.dp(context, 12);
        host.addView(filterRow, filterParams);
        filterRow.addView(MuiControls.text(context, theme, "lighto.editor.filter", 11, theme.onSurface()), MuiControls.weight());

        this.filterSwitch = MuiControls.switchControl(context, theme);
        this.filterSwitch.setEnabled(record.editable());
        this.filterSwitch.setChecked(record.hasFilter());
        this.filterSwitch.setOnCheckedChangeListener(new Checkable.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(View button, boolean checked) {
                if (refreshing || !record.editable()) return;
                if (checked) {
                    int rgb = picker == null ? 0xFFFFFF : picker.color() & 0xFFFFFF;
                    LightColorEditor.this.session.enableFilter(record.block(), rgb);
                } else {
                    LightColorEditor.this.session.maskFilter(record.block());
                }
            }
        });
        filterRow.addView(this.filterSwitch, MuiControls.wrap());

        LinearLayout actions = MuiControls.row(context);
        LinearLayout.LayoutParams actionParams = MuiControls.fill();
        actionParams.topMargin = MuiControls.dp(context, 16);
        host.addView(actions, actionParams);

        Button suggest = MuiControls.button(context, theme, "lighto.editor.action.suggest", true,
                view -> this.applySuggestion(record.block()));
        actions.addView(suggest, MuiControls.wrap());

        Button restore = MuiControls.button(context, theme, "lighto.editor.action.restore", true,
                view -> this.session.resetToDefault(record.block()));
        actions.addView(restore, this.toolbarButtonParams(context, 6));

        Button mask = this.confirmButton(context, theme, "lighto.editor.action.mask", "lighto.editor.confirm.sure",
                () -> this.session.mask(record.block()));
        actions.addView(mask, this.toolbarButtonParams(context, 6));

        this.updateDetail(record);
    }

    private @NotNull LinearLayout.LayoutParams blockParams(@NotNull Context context, int topMarginDp) {
        LinearLayout.LayoutParams params = MuiControls.fill();
        params.topMargin = MuiControls.dp(context, topMarginDp);
        return params;
    }

    private void onSessionChanged() {
        this.updateHistoryButtons();

        Block block = this.selectedBlock;
        if (block == null) return;

        LightColorRecord record = LightColorTable.describe(block);
        this.updateDetail(record);

        Entry entry = this.entryOf(block);
        MuiLazyList<Entry> list = this.list;
        if (entry != null && list != null) {
            entry.record = record;
            list.refreshRow(entry);
        }
    }

    private void updateDetail(@NotNull LightColorRecord record) {
        this.refreshing = true;
        try {
            this.updateLightInfo(record);
            if (this.picker != null) this.picker.color(0xFF000000 | this.roleColor(record));
            if (this.spreadBar != null) this.spreadBar.setProgress(Math.round(record.spread() * 100.0F));
            if (this.spreadValue != null) this.spreadValue.setText(String.format(Locale.ROOT, "%.2f", record.spread()));
            if (this.filterSwitch != null) {
                this.filterSwitch.setChecked(record.hasFilter());
            }
            if (this.preview != null) {
                this.preview.update(this.roleColor(record), record.spread(), record.emission());
            }
        } finally {
            this.refreshing = false;
        }
    }

    private void updateLightInfo(@NotNull LightColorRecord record) {
        TextView info = this.lightInfo;
        if (info == null) return;

        info.setText(MuiLocalization.get("lighto.editor.emission", record.emission()));
    }

    private void refreshPickerForRole() {
        MuiColorPicker picker = this.picker;
        Block block = this.selectedBlock;
        if (picker == null || block == null) return;

        this.updateDetail(LightColorTable.describe(block));
    }

    private void applySuggestion(@NotNull Block block) {
        SuggestedColors.Suggestion suggestion = SuggestedColors.suggest(block);
        if (suggestion == null) {
            this.setStatus(MuiLocalization.resolve("lighto.editor.notify.no_suggestion"));
            return;
        }

        this.session.batch(() -> {
            if (this.role == Role.FILTER) this.session.setFilterColor(block, suggestion.rgb());
            else this.session.setEmitterColor(block, suggestion.rgb());
        });
        this.setStatus(MuiLocalization.resolve(suggestion.confident()
                ? "lighto.editor.notify.suggested"
                : "lighto.editor.notify.suggested_unsure"));
    }

    private void fillUncolored() {
        List<Block> blocks = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        int skipped = 0;

        for (LightColorRecord record : LightColorTable.describeAll()) {
            if (!record.lit() || record.hasEmitter()) continue;

            SuggestedColors.Suggestion suggestion = SuggestedColors.suggest(record.block());
            if (suggestion == null || !suggestion.confident()) {
                skipped++;
                continue;
            }
            blocks.add(record.block());
            colors.add(suggestion.rgb());
        }

        if (blocks.isEmpty()) {
            this.setStatus(MuiLocalization.resolve("lighto.editor.notify.nothing_to_fill"));
            return;
        }

        this.session.batch(() -> {
            for (int index = 0; index < blocks.size(); index++) {
                this.session.setEmitterColor(blocks.get(index), colors.get(index));
            }
        });

        this.filterKind = FilterKind.CUSTOM;
        if (this.filterChips != null) this.filterChips.selected(FilterKind.CUSTOM);
        this.refreshMaster();
        this.setStatus(MuiLocalization.get("lighto.editor.notify.filled", blocks.size(), skipped));
    }

    private int roleColor(@NotNull LightColorRecord record) {
        if (this.role == Role.FILTER) return record.hasFilter() ? record.filterRgb() : 0xFFFFFF;
        return record.hasEmitter() ? record.emitterRgb() : 0xFFFFFF;
    }

    private void applyRoleColor(int rgb) {
        Block block = this.selectedBlock;
        if (block == null) return;

        if (this.role == Role.FILTER) this.session.setFilterColor(block, rgb);
        else this.session.setEmitterColor(block, rgb);
    }

    private void updateHistoryButtons() {
        Button undo = this.undoButton;
        Button redo = this.redoButton;
        if (undo != null) {
            undo.setEnabled(this.session.canUndo());
            undo.setAlpha(this.session.canUndo() ? 1.0F : 0.4F);
        }
        if (redo != null) {
            redo.setEnabled(this.session.canRedo());
            redo.setAlpha(this.session.canRedo() ? 1.0F : 0.4F);
        }
    }

    private @Nullable Entry entryOf(@Nullable Block block) {
        if (block == null) return null;
        for (Entry entry : this.visible) {
            if (entry.block == block) return entry;
        }
        return null;
    }

    private void addHeld() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;

        if (minecraft.player.getMainHandItem().getItem() instanceof BlockItem item) {
            this.add(item.getBlock());
        } else {
            this.setStatus(MuiLocalization.resolve("lighto.editor.notify.not_block"));
        }
    }

    private void addTargeted() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null && minecraft.hitResult instanceof BlockHitResult hit) {
            Block block = minecraft.level.getBlockState(hit.getBlockPos()).getBlock();
            this.add(block);
        } else {
            this.setStatus(MuiLocalization.resolve("lighto.editor.notify.no_target"));
        }
    }

    private void addById(@NotNull String id) {
        Block block = ColorLightColors.byId(id);
        if (block == null) {
            this.setStatus(MuiLocalization.get("lighto.editor.notify.unknown_block", id));
            return;
        }
        this.add(block);
    }

    private void add(@NotNull Block block) {
        this.session.addBlock(block, true, 0xFFFFFF);
        this.refreshMaster();
        this.select(block);
    }

    private void exportPack() {
        Path path = LightColorStore.exportPack(this.session.layer());
        if (path == null) {
            this.setStatus(MuiLocalization.resolve("lighto.editor.notify.export_failed"));
        } else {
            this.setStatus(MuiLocalization.get("lighto.editor.notify.exported", path.toString()));
        }
    }

    private void setStatus(@NotNull String text) {
        TextView label = this.status;
        if (label == null) return;

        label.setText(text);
        label.postDelayed(() -> {
            if (label.getText().toString().equals(text)) label.setText("");
        }, 4000L);
    }

    private @NotNull Button confirmButton(@NotNull Context context, @NotNull MuiTheme theme,
                                          @NotNull String labelKey, @NotNull String confirmKey, @NotNull Runnable action) {
        Button button = MuiControls.button(context, theme, labelKey, true, view -> {
        });
        button.setOnClickListener(view -> {
            long now = System.currentTimeMillis();
            if (confirmKey.equals(this.confirmAction) && now - this.confirmAt <= CONFIRM_WINDOW_MS) {
                this.confirmAction = null;
                button.setText(MuiLocalization.resolve(labelKey));
                action.run();
                return;
            }

            this.confirmAction = confirmKey;
            this.confirmAt = now;
            button.setText(MuiLocalization.resolve(confirmKey));
            button.postDelayed(() -> {
                if (confirmKey.equals(this.confirmAction)) {
                    this.confirmAction = null;
                    button.setText(MuiLocalization.resolve(labelKey));
                }
            }, CONFIRM_WINDOW_MS);
        });
        return button;
    }

    /**
     * Visible filters.
     */
    private enum FilterKind {
        ALL("lighto.editor.filter.all"),
        CUSTOM("lighto.editor.filter.custom"),
        UNLIT("lighto.editor.filter.unlit"),
        FILTER("lighto.editor.filter.filter");

        private final String key;

        FilterKind(String key) {
            this.key = key;
        }

        private @NotNull String label() {
            return this.key;
        }
    }

    /**
     * Which role the picker edits.
     */
    private enum Role {
        EMITTER("lighto.editor.role.emitter"),
        FILTER("lighto.editor.role.filter");

        private final String key;

        Role(String key) {
            this.key = key;
        }

        private @NotNull String label() {
            return this.key;
        }
    }

    /**
     * One list row. The record is mutable so a color edit can refresh a single visible row without
     * rebuilding the list.
     */
    private static final class Entry {
        private final Block block;
        private LightColorRecord record;

        private Entry(Block block, LightColorRecord record) {
            this.block = block;
            this.record = record;
        }
    }

    /**
     * Recycled row view.
     */
    private static final class RowView extends LinearLayout {
        private final BlockIconView icon;
        private final View swatch;
        private final TextView name;
        private final TextView id;
        private final MuiBadge state;

        private RowView(@NotNull Context context, @NotNull MuiTheme theme) {
            super(context);
            this.setOrientation(HORIZONTAL);
            this.setGravity(Gravity.CENTER_VERTICAL);
            this.setPadding(MuiControls.dp(context, 8), MuiControls.dp(context, 6),
                    MuiControls.dp(context, 8), MuiControls.dp(context, 6));

            this.icon = new BlockIconView(context);
            this.addView(this.icon, new LayoutParams(MuiControls.dp(context, 18), MuiControls.dp(context, 18)));

            this.swatch = new View(context);
            this.addView(this.swatch, new LayoutParams(MuiControls.dp(context, 12), MuiControls.dp(context, 28)));

            LinearLayout column = MuiControls.column(context);
            this.addView(column, new LayoutParams(0, MuiControls.WRAP, 1.0F));

            this.name = MuiControls.text(context, theme, "", 11, theme.onSurface());
            column.addView(this.name, MuiControls.fill());

            this.id = MuiControls.text(context, theme, "", 9, theme.onSurfaceVariant());
            column.addView(this.id, MuiControls.fill());

            this.state = new MuiBadge(context, theme, "", theme.onSurfaceVariant());
            this.addView(this.state, MuiControls.wrap());
        }

        private void bind(@NotNull LightColorRecord record, boolean selected, @NotNull MuiTheme theme) {
            this.name.setText(record.block().getName().getString());
            this.id.setText(ColorLightColors.idOf(record.block()));

            BlockIconView icon = this.icon;
            icon.setBlock(record.block());
            // The colour chip is only a stand-in for blocks that have no texture to show; the item
            // icon appears one tick after the row is first bound, so the decision cannot wait for it.
            this.swatch.setVisibility(BlockIconView.hasIcon(record.block()) ? GONE : VISIBLE);

            int color = record.hasEmitter() ? record.emitterRgb() : record.hasFilter() ? record.filterRgb() : 0x808080;
            ShapeDrawable drawable = new ShapeDrawable();
            drawable.setCornerRadius(MuiControls.dp(this.getContext(), 3));
            drawable.setColor(0xFF000000 | color);
            this.swatch.setBackground(drawable);

            this.state.text(stateKey(record.state()));
            this.state.accent(stateColor(record.state(), theme));

            this.setBackground(selected
                    ? new ColorDrawable(MuiControls.alpha(theme.primary(), 0.18F))
                    : new ColorDrawable(0x00000000));
        }

        private static @NotNull String stateKey(@NotNull LightColorRecord.State state) {
            return switch (state) {
                case DEFAULT -> "lighto.editor.state.default";
                case MODIFIED -> "lighto.editor.state.modified";
                case ADDED -> "lighto.editor.state.added";
                case MASKED -> "lighto.editor.state.masked";
                case API_LOCKED -> "lighto.editor.state.api";
            };
        }

        private static int stateColor(@NotNull LightColorRecord.State state, @NotNull MuiTheme theme) {
            return switch (state) {
                case DEFAULT -> theme.onSurfaceVariant();
                case MODIFIED -> 0xFF80CBC4;
                case ADDED -> 0xFF9CCC65;
                case MASKED -> 0xFFFF8A65;
                case API_LOCKED -> theme.error();
            };
        }
    }
}
