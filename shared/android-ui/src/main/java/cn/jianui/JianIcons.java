// SPDX-License-Identifier: Apache-2.0
package cn.jianui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;

/** Lucide 0.468.0 vectors; original ISC license in assets/licenses/jian-ui/lucide/. */
public final class JianIcons {
    private JianIcons() {}

    /** Unknown or null keys use the file icon. Prefer known keys listed in README. */
    public static int resource(String key) {
        if (key == null) return R.drawable.jian_ui_ic_file;
        switch (key) {
            case "home": return R.drawable.jian_ui_ic_home;
            case "bookmark": return R.drawable.jian_ui_ic_bookmark;
            case "tabs": return R.drawable.jian_ui_ic_tabs;
            case "globe": return R.drawable.jian_ui_ic_globe;
            case "back": return R.drawable.jian_ui_ic_back;
            case "more": return R.drawable.jian_ui_ic_more;
            case "help": return R.drawable.jian_ui_ic_help;
            case "add": return R.drawable.jian_ui_ic_add;
            case "close": return R.drawable.jian_ui_ic_close;
            case "undo": return R.drawable.jian_ui_ic_undo;
            case "redo": return R.drawable.jian_ui_ic_redo;
            case "bold": return R.drawable.jian_ui_ic_bold;
            case "italic": return R.drawable.jian_ui_ic_italic;
            case "heading": return R.drawable.jian_ui_ic_heading;
            case "list": return R.drawable.jian_ui_ic_list;
            case "ordered_list": return R.drawable.jian_ui_ic_ordered_list;
            case "task": return R.drawable.jian_ui_ic_task;
            case "quote": return R.drawable.jian_ui_ic_quote;
            case "code": return R.drawable.jian_ui_ic_code;
            case "table": return R.drawable.jian_ui_ic_table;
            case "link": return R.drawable.jian_ui_ic_link;
            case "search": return R.drawable.jian_ui_ic_search;
            case "outline": return R.drawable.jian_ui_ic_outline;
            case "chevron_down": return R.drawable.jian_ui_ic_chevron_down;
            case "chevron_right": return R.drawable.jian_ui_ic_chevron_right;
            case "check": return R.drawable.jian_ui_ic_check;
            case "save": return R.drawable.jian_ui_ic_save;
            case "folder": return R.drawable.jian_ui_ic_folder;
            case "file": return R.drawable.jian_ui_ic_file;
            case "copy": return R.drawable.jian_ui_ic_copy;
            case "print": return R.drawable.jian_ui_ic_print;
            case "source": return R.drawable.jian_ui_ic_source;
            case "preview": return R.drawable.jian_ui_ic_preview;
            case "previous": return R.drawable.jian_ui_ic_previous;
            case "next": return R.drawable.jian_ui_ic_next;
            case "pdf": return R.drawable.jian_ui_ic_pdf;
            case "video": return R.drawable.jian_ui_ic_video;
            case "download": return R.drawable.jian_ui_ic_download;
            case "package": return R.drawable.jian_ui_ic_package;
            case "player": return R.drawable.jian_ui_ic_player;
            case "refresh": return R.drawable.jian_ui_ic_refresh;
            case "share": return R.drawable.jian_ui_ic_share;
            case "info": return R.drawable.jian_ui_ic_info;
            case "settings": return R.drawable.jian_ui_ic_settings;
            case "play": return R.drawable.jian_ui_ic_play;
            case "pause": return R.drawable.jian_ui_ic_pause;
            case "rewind": return R.drawable.jian_ui_ic_rewind;
            case "forward": return R.drawable.jian_ui_ic_forward;
            case "rotate": return R.drawable.jian_ui_ic_rotate;
            case "expand": return R.drawable.jian_ui_ic_expand;
            case "ratio": return R.drawable.jian_ui_ic_ratio;
            case "volume": return R.drawable.jian_ui_ic_volume;
            case "modules": return R.drawable.jian_ui_ic_modules;
            case "trash": return R.drawable.jian_ui_ic_trash;
            case "clock": return R.drawable.jian_ui_ic_clock;
            case "keyboard": return R.drawable.jian_ui_ic_keyboard;
            case "edit": return R.drawable.jian_ui_ic_edit;
            case "image": return R.drawable.jian_ui_ic_image;
            case "check_circle": return R.drawable.jian_ui_ic_check_circle;
            case "lock": return R.drawable.jian_ui_ic_lock;
            default: return R.drawable.jian_ui_ic_file;
        }
    }

    /** Mutable per-call drawable with 24dp intrinsic/bounds size and caller-provided tint. */
    public static Drawable drawable(Context context, String key, int color) {
        Drawable icon = context.getDrawable(resource(key)).mutate();
        icon.setTint(color);
        if ("back".equals(key) || "chevron_right".equals(key)) {
            icon.setAutoMirrored(true);
            icon.setLayoutDirection(context.getResources().getConfiguration().getLayoutDirection());
        }
        int size = JianUi.dp(context, 24);
        icon.setBounds(0, 0, size, size);
        return icon;
    }

    /** Decorative image. Set description and accessibility explicitly for a meaningful image. */
    public static ImageView image(Context context, String key, int color, int sizeDp) {
        if (sizeDp <= 0) throw new IllegalArgumentException("Icon size must be positive");
        ImageView image = new ImageView(context);
        image.setImageDrawable(drawable(context, key, color));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = JianUi.dp(context, sizeDp);
        image.setMinimumWidth(size);
        image.setMinimumHeight(size);
        return image;
    }

    public static ImageButton button(Context context, String key, CharSequence description, Runnable action) {
        return button(context, key, description, JianUi.ICON_DEFAULT, action);
    }

    /** 48dp target, 24dp icon, tooltip/description, and disabled tint. Action must not be null. */
    public static ImageButton button(Context context, String key, CharSequence description, int color,
                                     Runnable action) {
        if (description == null || TextUtils.getTrimmedLength(description) == 0) {
            throw new IllegalArgumentException("Icon button requires a description");
        }
        if (action == null) throw new IllegalArgumentException("Icon button action must not be null");
        ImageButton button = new ImageButton(context);
        button.setImageDrawable(drawable(context, key, color));
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int size = JianUi.dp(context, JianUi.TOUCH_TARGET);
        int padding = JianUi.dp(context, 12);
        button.setMinimumWidth(size);
        button.setMinimumHeight(size);
        button.setPadding(padding, padding, padding, padding);
        JianUi.styleIconButton(context, button, color);
        button.setOnClickListener(view -> action.run());
        button.setFocusable(true);
        return button;
    }
}
