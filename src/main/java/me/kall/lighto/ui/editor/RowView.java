package me.kall.lighto.ui.editor;

import icyllis.modernui.core.Context;
import icyllis.modernui.graphics.drawable.ColorDrawable;
import icyllis.modernui.graphics.drawable.ShapeDrawable;
import icyllis.modernui.view.Gravity;
import icyllis.modernui.view.View;
import icyllis.modernui.widget.LinearLayout;
import icyllis.modernui.widget.TextView;
import me.kall.lighto.edit.LightColorRecord;
import me.kall.lighto.table.BlockIds;
import me.kall.lighto.ui.widget.BlockIconView;
import me.kall.narutoui.mui.layout.MuiControls;
import me.kall.narutoui.mui.theme.MuiTheme;
import me.kall.narutoui.mui.widget.MuiBadge;
import org.jetbrains.annotations.NotNull;

/**
 * Recycled row view.
 */
final class RowView extends LinearLayout {
    private final BlockIconView icon;
    private final View swatch;
    private final TextView name;
    private final TextView id;
    private final MuiBadge state;

    RowView(@NotNull Context context, @NotNull MuiTheme theme) {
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

    void bind(@NotNull LightColorRecord record, boolean selected, @NotNull MuiTheme theme) {
        this.name.setText(record.block().getName().getString());
        this.id.setText(BlockIds.idOf(record.block()));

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
