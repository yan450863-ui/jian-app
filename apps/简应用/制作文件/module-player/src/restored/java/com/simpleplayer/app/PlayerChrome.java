package com.simpleplayer.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;

import cn.jianapp.JianV3;
import cn.jianui.JianUi;

/** Media accents over the host's existing page layout and inset handling. */
public final class PlayerChrome {
    public static final int RIPPLE = (JianV3.VIDEO_INK & 0x00ffffff) | 0x22000000;

    private PlayerChrome() {}

    public static void tintAction(MaterialButton button) {
        ColorStateList ink = JianUi.stateColors(JianV3.VIDEO_INK, JianV3.VIDEO_INK);
        button.setTextColor(ink);
        button.setIconTint(ink);
        button.setRippleColor(ColorStateList.valueOf(RIPPLE));
        button.setStrokeWidth(Math.round(2 * button.getResources().getDisplayMetrics().density));
        button.setStrokeColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_enabled, android.R.attr.state_focused}, new int[]{}},
                new int[]{JianV3.VIDEO_INK, Color.TRANSPARENT}));
    }

    static void styleButton(MaterialButton button, boolean primary) {
        tintAction(button);
        button.setBackgroundTintList(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{JianUi.DISABLED_BG, primary ? JianV3.VIDEO_INK : JianV3.VIDEO_FILL}));
        if (primary) {
            button.setTextColor(JianUi.stateColors(Color.WHITE, Color.WHITE));
            button.setIconTint(button.getTextColors());
            button.setRippleColor(ColorStateList.valueOf(JianUi.PRIMARY_RIPPLE));
            button.setStrokeColor(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_enabled, android.R.attr.state_focused}, new int[]{}},
                    new int[]{Color.WHITE, Color.TRANSPARENT}));
        }
    }

    static ColorStateList checkedColors(int off, int on, int disabled) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{disabled, on, off});
    }

    @SuppressWarnings("deprecation")
    static LinearLayout root(Activity activity) {
        LinearLayout root = JianUi.root(activity);
        root.setBackgroundColor(JianV3.BACKGROUND);
        activity.getWindow().setStatusBarColor(JianV3.BACKGROUND);
        activity.getWindow().setNavigationBarColor(JianV3.BACKGROUND);
        return root;
    }

    static LinearLayout toolbar(Activity activity, String title, Runnable onBack) {
        LinearLayout bar = JianUi.toolbar(activity, title, onBack);
        bar.setBackgroundColor(JianV3.BACKGROUND);
        for (int i = 0; i < bar.getChildCount(); i++) {
            if (bar.getChildAt(i) instanceof TextView) {
                ((TextView) bar.getChildAt(i)).setTextColor(JianV3.TEXT);
            }
        }
        return bar;
    }

    static LinearLayout page(Activity activity, String title, Runnable onBack) {
        LinearLayout root = root(activity);
        root.addView(toolbar(activity, title, onBack));
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = JianUi.content(activity);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        activity.setContentView(root);
        return content;
    }

    static LinearLayout card(Activity activity) {
        LinearLayout card = JianUi.card(activity);
        card.setBackground(JianUi.shape(activity, JianV3.SURFACE, JianUi.CARD_RADIUS, JianV3.VIDEO_FILL));
        return card;
    }
}
