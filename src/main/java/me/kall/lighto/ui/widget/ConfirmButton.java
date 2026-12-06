package me.kall.lighto.ui.widget;

import icyllis.modernui.core.Context;
import icyllis.modernui.widget.Button;
import me.kall.narutoui.mui.layout.MuiControls;
import me.kall.narutoui.mui.theme.MuiTheme;
import me.kall.narutoui.mui.util.MuiLocalization;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A button that asks for a second click before running its action.
 *
 * <p>One instance keeps the confirmation state for the whole screen, so clicking a different
 * confirm button does not leave the first one armed.
 */
public final class ConfirmButton {
    private static final long CONFIRM_WINDOW_MS = 3000L;

    private @Nullable String confirmAction;
    private long confirmAt;

    public @NotNull Button create(@NotNull Context context, @NotNull MuiTheme theme,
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
}
