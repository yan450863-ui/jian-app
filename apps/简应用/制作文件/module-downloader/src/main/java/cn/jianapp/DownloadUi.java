package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import androidx.appcompat.app.AlertDialog;

/** Adapts the host theme and tokens to the controls shared by download screens. */
final class DownloadUi {
    private DownloadUi() { }

    static Context theme(Activity activity) {
        return new ContextThemeWrapper(activity, cn.jianapp.common.R.style.Theme_JianHostMaterial);
    }

    static MaterialButton action(Context theme, String label, String icon, boolean primary, Runnable run) {
        MaterialButton button = new MaterialButton(theme, null, primary
                ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonTonalStyle);
        button.setAllCaps(false);
        button.setText(label);
        int target = cn.jianui.JianUi.dp(theme, 48);
        button.setMinWidth(target);
        button.setMinimumWidth(target);
        button.setMinHeight(target);
        button.setMinimumHeight(target);
        button.setFocusable(true);
        button.setBackgroundTintList(enabledColors(primary ? JianV3.DOWNLOAD_INK : JianV3.DOWNLOAD_FILL,
                ToolUi.DISABLED_BG));
        ColorStateList foreground = enabledColors(primary ? ToolUi.ON_BRAND_STRONG : JianV3.DOWNLOAD_INK,
                ToolUi.DISABLED_TEXT);
        button.setTextColor(foreground);
        button.setIconTint(foreground);
        button.setRippleColor(ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(
                primary ? ToolUi.ON_BRAND_STRONG : JianV3.DOWNLOAD_INK, 32)));
        if (icon != null) {
            button.setIconResource(AppIcons.resource(icon));
            button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
            button.setIconSize(cn.jianui.JianUi.dp(theme, 20));
        }
        if (run != null) button.setOnClickListener(v -> run.run());
        return button;
    }

    private static ColorStateList enabledColors(int enabled, int disabled) {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{disabled, enabled});
    }

    static ColorStateList accentForeground() {
        return enabledColors(JianV3.DOWNLOAD_INK, ToolUi.DISABLED_TEXT);
    }

    static LinearLayout container(Activity activity) {
        LinearLayout group = ToolUi.groupCard(activity);
        group.setBackground(ToolUi.shape(activity, JianV3.DOWNLOAD_FILL, cn.jianui.JianUi.GROUP_RADIUS, 0));
        return group;
    }

    static LinearProgressIndicator progress(Context theme, int max, String label) {
        LinearProgressIndicator bar = new LinearProgressIndicator(theme);
        bar.setMax(max);
        bar.setContentDescription(label);
        bar.setIndicatorColor(JianV3.DOWNLOAD_INK);
        bar.setTrackColor(JianV3.DOWNLOAD_FILL);
        bar.setTrackThickness(cn.jianui.JianUi.dp(theme, 4));
        bar.setTrackCornerRadius(cn.jianui.JianUi.dp(theme, 2));
        return bar;
    }

    static CheckBox checkBox(Context theme, String label) {
        CheckBox check = new CheckBox(theme);
        check.setText(label);
        check.setTextColor(ToolUi.TEXT_PRIMARY);
        check.setButtonTintList(ToolUi.stateColors(ToolUi.OUTLINE_INTERACTIVE, JianV3.DOWNLOAD_INK));
        check.setMinimumHeight(cn.jianui.JianUi.dp(theme, 48));
        return check;
    }

    static TextView label(Activity activity, LinearLayout parent, String text, View field, int topGap) {
        if (field.getId() == View.NO_ID) field.setId(View.generateViewId());
        TextView label = ToolUi.text(activity, text, 14);
        label.setLabelFor(field.getId());
        ToolUi.add(activity, parent, label, topGap);
        return label;
    }

    static TextView heading(Activity activity, String label, int sp) {
        TextView heading = ToolUi.text(activity, label, sp);
        heading.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }

    static void status(TextView view, String text, int color) {
        if (view.getCurrentTextColor() != color) view.setTextColor(color);
        if (!android.text.TextUtils.equals(view.getText(), text)) view.setText(text);
        int visibility = android.text.TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
    }

    static MaterialAlertDialogBuilder dialog(Context theme) {
        return new MaterialAlertDialogBuilder(theme);
    }

    static void danger(AlertDialog dialog, int which) {
        TextView button = dialog.getButton(which);
        if (button != null) button.setTextColor(ToolUi.ERROR);
    }
}
