package cn.jianapp;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import cn.jianapp.viewer.R;
import cn.jianui.JianUi;
import com.google.android.material.button.MaterialButton;

/** Material actions and status roles for the viewer screens. */
final class ViewerButtons {
    enum Tone {
        NEUTRAL(ToolUi.SURFACE_GROUP, ToolUi.TEXT_SECONDARY),
        SUCCESS(ToolUi.SUCCESS_CONTAINER, ToolUi.SUCCESS),
        WARNING(ToolUi.WARNING_CONTAINER, ToolUi.WARNING),
        ERROR(ToolUi.ERROR_CONTAINER, ToolUi.ERROR);

        final int background, foreground;
        Tone(int background, int foreground) {
            this.background = background;
            this.foreground = foreground;
        }
    }

    private ViewerButtons() { }

    static void status(TextView view, CharSequence message, Tone tone) {
        view.setTextColor(tone.foreground);
        view.setBackgroundTintList(ColorStateList.valueOf(tone.background));
        view.setText(message);
    }

    static MaterialButton action(Activity activity, String label, boolean primary, Runnable onClick) {
        return action(activity, label, primary, 0, onClick);
    }

    static MaterialButton action(Activity activity, String label, boolean primary, int icon, Runnable onClick) {
        int style = primary ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonTonalStyle;
        MaterialButton button = new MaterialButton(activity, null, style);
        button.setText(label);
        if (!primary) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            button.setBackgroundTintList(new ColorStateList(states,
                    new int[]{ToolUi.DISABLED_BG, JianV3.DOCUMENT_FILL}));
            ColorStateList foreground = new ColorStateList(states,
                    new int[]{ToolUi.DISABLED_TEXT, JianV3.DOCUMENT_INK});
            button.setTextColor(foreground);
            button.setIconTint(foreground);
        }
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        }
        int touchTarget = ToolUi.dp(activity, 48);
        button.setMinHeight(touchTarget);
        button.setMinWidth(touchTarget);
        button.setOnClickListener(view -> onClick.run());
        return button;
    }

    static MaterialButton tile(Activity activity, String label, int icon, boolean hero,
                               int fill, int ink, Runnable onClick) {
        int overlay = hero ? R.style.ThemeOverlay_JianViewer_Hero : R.style.ThemeOverlay_JianViewer_Tile;
        MaterialButton button = new MaterialButton(new ContextThemeWrapper(activity, overlay));
        button.setText(label);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setIconResource(icon);
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        ColorStateList foreground = new ColorStateList(states,
                new int[]{JianUi.DISABLED_TEXT, activity.getColor(ink)});
        button.setTextColor(foreground);
        button.setIconTint(foreground);
        button.setBackgroundTintList(new ColorStateList(states,
                new int[]{JianUi.DISABLED_BG, activity.getColor(fill)}));
        button.setStrokeWidth(ToolUi.dp(activity, 2));
        button.setStrokeColor(new ColorStateList(
                new int[][]{{android.R.attr.state_enabled, android.R.attr.state_focused}, {}},
                new int[]{activity.getColor(ink), Color.TRANSPARENT}));
        if (hero) {
            button.setSecondaryIconResource(R.drawable.viewer_m3_chevron_right);
            button.setSecondaryIconTint(foreground);
        }
        button.setOnClickListener(view -> onClick.run());
        return button;
    }

    static void header(Activity activity, LinearLayout root, String title) {
        ToolUi.header(activity, root, title);
        if (!(root.getChildAt(0) instanceof LinearLayout row)) return;
        View first = row.getChildAt(0);
        if (first instanceof ImageButton back) back.setImageResource(R.drawable.viewer_m3_arrow_back);
        View last = row.getChildAt(row.getChildCount() - 1);
        if (last instanceof ImageButton help && last != first) {
            help.setImageResource(cn.jianapp.common.R.drawable.ic_m3_help);
        }
    }
}
