// SPDX-License-Identifier: Apache-2.0
package cn.jianui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Light Clean Blue framework View components shared by Jian applications.
 * Create and update Views on the main thread. No navigation or business state is owned here.
 */
public final class JianUi {
    public static final int BRAND = 0xff4e8fd9;
    public static final int BRAND_STRONG = 0xff2867b2;
    public static final int ON_BRAND_STRONG = 0xffffffff;
    public static final int BRAND_CONTAINER = 0xffe7f1ff;
    public static final int ON_BRAND_CONTAINER = 0xff245b9c;
    public static final int SURFACE_GROUP = 0xfff1f6fd;
    public static final int BACKGROUND = 0xfff7faff;
    public static final int SURFACE = 0xffffffff;
    public static final int TEXT_PRIMARY = 0xff1f2a37;
    public static final int TEXT_SECONDARY = 0xff5c6b80;
    public static final int ICON_DEFAULT = 0xff334155;
    public static final int OUTLINE_SUBTLE = 0xffe5ecf5;
    public static final int OUTLINE_INTERACTIVE = 0xff7b8da7;
    public static final int PRESSED = 0xffd5e6fc;
    public static final int PRIMARY_PRESSED = 0xff215a9d;
    public static final int DISABLED_BG = SURFACE_GROUP;
    public static final int DISABLED_TEXT = 0xffa3afbf;
    public static final int SCRIM = 0x52000000;
    public static final int SUCCESS = 0xff18794e;
    public static final int SUCCESS_CONTAINER = 0xffe8f5ee;
    public static final int WARNING = 0xff986000;
    public static final int WARNING_CONTAINER = 0xfffff3dc;
    public static final int ERROR = 0xffb42336;
    public static final int ERROR_CONTAINER = 0xfffdecef;
    public static final int PROGRESS_TRACK = BRAND_CONTAINER;
    // Compatibility aliases: retain compile-time constants for existing callers.
    public static final int BG = BACKGROUND, TEXT = TEXT_PRIMARY, ACCENT = BRAND_STRONG;
    public static final int SHELL = SURFACE_GROUP, MUTED = TEXT_SECONDARY, LINE = OUTLINE_SUBTLE;
    public static final int SOFT = BRAND_CONTAINER, BUTTON_BORDER = OUTLINE_INTERACTIVE;
    public static final int SELECTED_BORDER = BRAND_STRONG;
    public static final int RIPPLE = 0x222867b2;
    public static final int ICON_RIPPLE = 0x202867b2;
    // Dark overlay keeps small white primary-button text above 4.5:1 while pressed.
    public static final int PRIMARY_RIPPLE = 0x18000000;

    // Values below are dp. Text sizes passed to text() are sp.
    public static final int PAGE_HORIZONTAL = 16;
    public static final int PAGE_TOP = 12;
    public static final int PAGE_BOTTOM = 28;
    public static final int TOUCH_TARGET = 48;
    public static final int TOOLBAR_MIN_HEIGHT = 56;
    public static final int CONTROL_RADIUS = 16;
    public static final int CARD_RADIUS = 20;
    public static final int CARD_PADDING = 16;
    public static final int GROUP_RADIUS = 24;
    public static final int ADDRESS_RADIUS = 26;
    public static final int SHEET_TOP_RADIUS = 28;
    public static final int GAP = 12;

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private JianUi() {}

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** Light system bars; call before installing a manually composed content view. */
    @SuppressWarnings("deprecation")
    public static void window(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            if (decor.isAttachedToWindow()) {
                lightSystemBars(decor);
            } else {
                decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View view) {
                        lightSystemBars(view);
                        view.removeOnAttachStateChangeListener(this);
                    }
                    @Override public void onViewDetachedFromWindow(View view) {}
                });
            }
        } else {
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    /**
     * Vertical page shell, suitable for a WebView/list as well as a scrollable tools page.
     * Owns edge-to-edge/IME insets on API 35+. Do not add another inset handler to this root.
     * This method does not call setContentView().
     */
    @SuppressWarnings("deprecation") // Explicit edge-to-edge on API 35 even in hosts targeting older SDKs.
    public static LinearLayout root(Activity activity) {
        window(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setLayoutParams(new ViewGroup.LayoutParams(MATCH, MATCH));
        if (Build.VERSION.SDK_INT >= 29) root.setForceDarkAllowed(false);
        if (Build.VERSION.SDK_INT >= 35) {
            activity.getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(Math.max(bars.left, ime.left), Math.max(bars.top, ime.top),
                        Math.max(bars.right, ime.right), Math.max(bars.bottom, ime.bottom));
                // Descendants must not apply these same insets a second time.
                return WindowInsets.CONSUMED;
            });
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    view.requestApplyInsets();
                }
                @Override public void onViewDetachedFromWindow(View view) {}
            });
        }
        return root;
    }

    /** Scrollable page with an explicit back callback; null omits the back button. */
    public static LinearLayout page(Activity activity, CharSequence title, Runnable onBack,
                                    View... actions) {
        LinearLayout root = root(activity);
        root.addView(toolbar(activity, title, onBack, actions));
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        LinearLayout content = content(activity);
        scroll.addView(content, new ScrollView.LayoutParams(MATCH, WRAP));
        activity.setContentView(root);
        return content;
    }

    /** Padded vertical content container; no scrolling and no system bar insets. */
    public static LinearLayout content(Context context) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(context, PAGE_HORIZONTAL), dp(context, PAGE_TOP),
                dp(context, PAGE_HORIZONTAL), dp(context, PAGE_BOTTOM));
        return content;
    }

    /**
     * Framework toolbar with optional back and caller-supplied actions. Prefer icon buttons;
     * keep at most two trailing actions and put the rest in a caller-owned overflow menu.
     */
    public static LinearLayout toolbar(Context context, CharSequence title, Runnable onBack,
                                       View... actions) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
        row.setMinimumHeight(dp(context, TOOLBAR_MIN_HEIGHT));
        row.setBackgroundColor(BG);
        row.setTag("jian-toolbar");
        row.setLayoutParams(new LinearLayout.LayoutParams(MATCH, WRAP));
        if (onBack != null) {
            row.addView(JianIcons.button(context, "back", "返回", onBack),
                    new LinearLayout.LayoutParams(dp(context, TOUCH_TARGET), dp(context, TOUCH_TARGET)));
        }
        TextView name = title(context, title);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, WRAP, 1);
        titleParams.setMarginStart(dp(context, onBack == null ? 12 : 4));
        row.addView(name, titleParams);
        if (actions != null) {
            for (View action : actions) {
                if (action == null) continue;
                action.setMinimumWidth(dp(context, TOUCH_TARGET));
                action.setMinimumHeight(dp(context, TOUCH_TARGET));
                row.addView(action, new LinearLayout.LayoutParams(WRAP, WRAP));
            }
        }
        return row;
    }

    public static TextView title(Context context, CharSequence value) {
        TextView title = text(context, value, 20);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        heading(title);
        return title;
    }

    public static TextView text(Context context, CharSequence value, int sizeSp) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(TEXT);
        text.setTypeface(Typeface.DEFAULT);
        text.setLineSpacing(dp(context, 2), 1);
        return text;
    }

    public static TextView subtitle(Context context, CharSequence value) {
        TextView text = text(context, value, 13);
        text.setTextColor(MUTED);
        return text;
    }

    /** Updating setText() politely announces status changes to accessibility services. */
    public static TextView status(Context context, CharSequence value) {
        TextView text = subtitle(context, value);
        text.setTextColor(ON_BRAND_CONTAINER);
        text.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        text.setBackground(shape(context, SOFT, 10, 0));
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return text;
    }

    public static void section(Context context, LinearLayout parent, CharSequence title,
                               CharSequence detail) {
        TextView heading = text(context, title, 16);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading(heading);
        add(context, parent, heading, 20);
        if (!TextUtils.isEmpty(detail)) add(context, parent, subtitle(context, detail), 5);
    }

    /** Caller owns inputType, imeOptions, label, validation and saved state. */
    public static EditText input(Context context, CharSequence hint) {
        EditText input = new EditText(context);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setHint(hint);
        input.setTextSize(15);
        input.setTypeface(Typeface.DEFAULT);
        input.setMinHeight(dp(context, 52));
        // setSingleLine(true) replaces TextView's pixel minimum with a line count.
        input.setMinimumHeight(dp(context, 52));
        input.setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10));
        styleInput(context, input);
        return input;
    }

    /** Styles only; keeps text, inputType, listeners, selection, and window/IME behavior. */
    public static void styleInput(Context context, EditText input) { styleInput(context, input, false); }

    public static void styleInput(Context context, EditText input, boolean error) {
        styleInputSurface(context, input, CONTROL_RADIUS, SURFACE, OUTLINE_INTERACTIVE, error);
    }

    public static void styleAddressInput(Context context, EditText input) {
        styleInputSurface(context, input, ADDRESS_RADIUS, SURFACE_GROUP, OUTLINE_SUBTLE, false);
    }

    private static void styleInputSurface(Context context, EditText input, int radius,
                                           int fill, int border, boolean error) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(context, DISABLED_BG, radius, OUTLINE_SUBTLE));
        states.addState(new int[]{android.R.attr.state_focused}, bordered(context, fill, radius, error ? ERROR : BRAND_STRONG, 2));
        states.addState(new int[]{}, bordered(context, fill, radius, error ? ERROR : border, error ? 2 : 1));
        flat(input);
        input.setBackground(states);
        input.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{DISABLED_TEXT, TEXT_PRIMARY}));
        input.setHintTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{DISABLED_TEXT, TEXT_SECONDARY}));
    }

    public static TextView button(Context context, CharSequence label, Runnable action) {
        requireLabel(label);
        requireAction(action);
        TextView button = text(context, label, 14);
        button.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setOnClickListener(view -> action.run());
        button.setFocusable(true);
        button.setAccessibilityDelegate(buttonSemantics());
        styleButton(context, button, false);
        return button;
    }

    public static TextView primary(Context context, CharSequence label, Runnable action) {
        TextView button = button(context, label, action);
        styleButton(context, button, true);
        return button;
    }

    /** Same 48dp minimum target as a regular button; never shrinks accessibility hit area. */
    public static TextView compact(Context context, CharSequence label, Runnable action) {
        return button(context, label, action);
    }

    public static TextView headerAction(Context context, CharSequence label, Runnable action) {
        TextView button = button(context, label, action);
        styleHeaderAction(context, button);
        return button;
    }

    public static void styleButton(Context context, TextView button, boolean primary) {
        StateListDrawable surfaces = new StateListDrawable();
        surfaces.addState(new int[]{-android.R.attr.state_enabled},
                shape(context, DISABLED_BG, CONTROL_RADIUS, 0));
        surfaces.addState(new int[]{android.R.attr.state_selected, android.R.attr.state_pressed},
                shape(context, PRESSED, CONTROL_RADIUS, BRAND_STRONG));
        surfaces.addState(new int[]{android.R.attr.state_checked, android.R.attr.state_pressed},
                shape(context, PRESSED, CONTROL_RADIUS, BRAND_STRONG));
        surfaces.addState(new int[]{android.R.attr.state_selected, android.R.attr.state_focused},
                bordered(context, BRAND_CONTAINER, CONTROL_RADIUS, BRAND_STRONG, 2));
        surfaces.addState(new int[]{android.R.attr.state_checked, android.R.attr.state_focused},
                bordered(context, BRAND_CONTAINER, CONTROL_RADIUS, BRAND_STRONG, 2));
        surfaces.addState(new int[]{android.R.attr.state_selected},
                shape(context, BRAND_CONTAINER, CONTROL_RADIUS, BRAND_STRONG));
        surfaces.addState(new int[]{android.R.attr.state_checked},
                shape(context, BRAND_CONTAINER, CONTROL_RADIUS, BRAND_STRONG));
        surfaces.addState(new int[]{android.R.attr.state_pressed},
                shape(context, primary ? PRIMARY_PRESSED : PRESSED, CONTROL_RADIUS, primary ? 0 : BRAND_STRONG));
        surfaces.addState(new int[]{android.R.attr.state_focused},
                bordered(context, primary ? PRIMARY_PRESSED : SURFACE_GROUP, CONTROL_RADIUS,
                        primary ? ON_BRAND_STRONG : BRAND_STRONG, 2));
        surfaces.addState(new int[]{},
                shape(context, primary ? BRAND_STRONG : SURFACE, CONTROL_RADIUS,
                        primary ? 0 : OUTLINE_INTERACTIVE));
        flat(button);
        ColorStateList ripple = primary ? new ColorStateList(new int[][]{
                new int[]{android.R.attr.state_selected}, new int[]{android.R.attr.state_checked}, new int[]{}
        }, new int[]{RIPPLE, RIPPLE, PRIMARY_RIPPLE}) : ColorStateList.valueOf(RIPPLE);
        button.setBackground(new RippleDrawable(ripple, surfaces, null));
        button.setTextColor(new ColorStateList(new int[][]{
                new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_selected}, new int[]{android.R.attr.state_checked},
                new int[]{android.R.attr.state_pressed}, new int[]{android.R.attr.state_focused}, new int[]{}
        }, new int[]{DISABLED_TEXT, ON_BRAND_CONTAINER, ON_BRAND_CONTAINER,
                primary ? ON_BRAND_STRONG : ON_BRAND_CONTAINER, primary ? ON_BRAND_STRONG : ON_BRAND_CONTAINER,
                primary ? ON_BRAND_STRONG : TEXT_PRIMARY}));
        button.setCompoundDrawableTintList(button.getTextColors());
        button.setMinWidth(dp(context, TOUCH_TARGET));
        button.setMinHeight(dp(context, TOUCH_TARGET));
        button.setMinimumWidth(dp(context, TOUCH_TARGET));
        button.setMinimumHeight(dp(context, TOUCH_TARGET));
        button.setGravity(Gravity.CENTER);
    }

    /** Shared tint for checkbox/switch/icon states; disabled never masquerades as normal text. */
    public static ColorStateList stateColors(int normal, int selected) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_selected}, new int[]{android.R.attr.state_checked},
                new int[]{android.R.attr.state_focused}, new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{DISABLED_TEXT, selected, selected, selected, selected, normal});
    }

    public static void styleIconButton(Context context, ImageButton button, int defaultColor) {
        flat(button);
        button.setBackground(interactiveSurface(context, 0, 12, 0));
        button.setImageTintList(stateColors(defaultColor, BRAND_STRONG));
        button.setMinimumWidth(dp(context, TOUCH_TARGET));
        button.setMinimumHeight(dp(context, TOUCH_TARGET));
    }

    public static void styleHeaderAction(Context context, TextView button) {
        flat(button);
        button.setBackground(interactiveSurface(context, 0, 12, 0));
        button.setTextColor(stateColors(TEXT_PRIMARY, ON_BRAND_CONTAINER));
        button.setCompoundDrawableTintList(button.getTextColors());
        button.setMinWidth(dp(context, TOUCH_TARGET));
        button.setMinHeight(dp(context, TOUCH_TARGET));
    }

    private static void flat(View view) {
        view.setStateListAnimator(null);
        view.setElevation(0);
        view.setTranslationZ(0);
        view.setBackgroundTintList(null);
    }

    private static RippleDrawable interactiveSurface(Context context, int fill, int radius, int border) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(context, DISABLED_BG, radius, 0));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(context, PRESSED, radius, BRAND_STRONG));
        states.addState(new int[]{android.R.attr.state_focused}, bordered(context, BRAND_CONTAINER, radius, BRAND_STRONG, 2));
        states.addState(new int[]{android.R.attr.state_selected}, shape(context, BRAND_CONTAINER, radius, BRAND_STRONG));
        states.addState(new int[]{android.R.attr.state_checked}, shape(context, BRAND_CONTAINER, radius, BRAND_STRONG));
        states.addState(new int[]{}, shape(context, fill, radius, border));
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), states, null);
    }

    private static GradientDrawable bordered(Context context, int fill, int radius, int border, int strokeDp) {
        GradientDrawable result = shape(context, fill, radius, 0);
        if (border != 0) result.setStroke(dp(context, strokeDp), border);
        return result;
    }

    public static GradientDrawable shape(Context context, int color, int radiusDp, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        if (border != 0) shape.setStroke(dp(context, 1), border);
        return shape;
    }

    public static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, CARD_PADDING);
        card.setPadding(padding, padding, padding, padding);
        card.setBackground(shape(context, SURFACE, CARD_RADIUS, LINE));
        return card;
    }

    public static LinearLayout groupCard(Context context) {
        LinearLayout card = card(context);
        card.setBackground(shape(context, SURFACE_GROUP, GROUP_RADIUS, 0));
        return card;
    }

    public static ImageView leadingIcon(Context context, LinearLayout parent, String key) {
        ImageView icon = JianIcons.image(context, key, ACCENT, 28);
        parent.addView(icon, new LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)));
        return icon;
    }

    /** Static information when action is null; a single accessible clickable row otherwise. */
    public static LinearLayout listRow(Context context, String iconKey, CharSequence title,
                                       CharSequence detail, Runnable action) {
        requireLabel(title);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 64));
        row.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        if (!TextUtils.isEmpty(iconKey)) {
            ImageView icon = JianIcons.image(context, iconKey, ICON_DEFAULT, 24);
            icon.setDuplicateParentStateEnabled(true);
            icon.setImageTintList(stateColors(ICON_DEFAULT, BRAND_STRONG));
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24));
            iconParams.setMarginEnd(dp(context, 12));
            row.addView(icon, iconParams);
        }
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setDuplicateParentStateEnabled(true);
        TextView label = text(context, title, 15);
        label.setDuplicateParentStateEnabled(true);
        label.setTextColor(stateColors(TEXT_PRIMARY, ON_BRAND_CONTAINER));
        labels.addView(label, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (!TextUtils.isEmpty(detail)) {
            TextView note = subtitle(context, detail);
            note.setDuplicateParentStateEnabled(true);
            note.setTextColor(stateColors(TEXT_SECONDARY, ON_BRAND_CONTAINER));
            add(context, labels, note, 4);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (action == null) {
            row.setBackground(shape(context, SURFACE, CONTROL_RADIUS, LINE));
        } else {
            ImageView arrow = JianIcons.image(context, "chevron_right", MUTED, 20);
            LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(context, 20), dp(context, 20));
            arrowParams.setMarginStart(dp(context, 8));
            row.addView(arrow, arrowParams);
            row.setBackground(interactiveSurface(context, SURFACE, CONTROL_RADIUS, LINE));
            row.setOnClickListener(view -> action.run());
            row.setFocusable(true);
            row.setContentDescription(TextUtils.isEmpty(detail) ? title : TextUtils.concat(title, "，", detail));
            labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            row.setAccessibilityDelegate(buttonSemantics());
        }
        return row;
    }

    /** Optional action requires both a non-empty label and callback, or both must be absent. */
    public static LinearLayout emptyState(Context context, String iconKey, CharSequence title,
                                          CharSequence detail, CharSequence actionLabel,
                                          Runnable action) {
        requireLabel(title);
        if (TextUtils.isEmpty(actionLabel) != (action == null)) {
            throw new IllegalArgumentException("Supply both actionLabel and action, or neither");
        }
        LinearLayout state = card(context);
        if (!TextUtils.isEmpty(iconKey)) leadingIcon(context, state, iconKey);
        TextView heading = text(context, title, 16);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading(heading);
        add(context, state, heading, TextUtils.isEmpty(iconKey) ? 0 : 12);
        if (!TextUtils.isEmpty(detail)) add(context, state, subtitle(context, detail), 5);
        if (action != null) add(context, state, button(context, actionLabel, action), 16);
        return state;
    }

    public static LinearLayout errorState(Context context, CharSequence title, CharSequence detail,
                                          CharSequence actionLabel, Runnable action) {
        LinearLayout state = emptyState(context, "info", title, detail, actionLabel, action);
        ((ImageView) state.getChildAt(0)).setImageTintList(ColorStateList.valueOf(ERROR));
        ((TextView) state.getChildAt(1)).setTextColor(ERROR);
        return state;
    }

    public static void add(Context context, LinearLayout parent, View view, int topGapDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(context, topGapDp);
        parent.addView(view, params);
    }

    /** Equal-width action row; stacks for large text or insufficient 48dp touch targets. */
    public static LinearLayout row(Context context, LinearLayout parent, View... views) {
        LinearLayout row = new ActionRow(context, views);
        add(context, parent, row, GAP);
        return row;
    }

    /** Simple acknowledgement only. Use a caller-owned AlertDialog for retry/permission choices. */
    public static void error(Activity activity, CharSequence title, CharSequence message) {
        if (!activity.isFinishing() && !activity.isDestroyed()) {
            new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                    .setPositiveButton("知道了", null).show();
        }
    }

    private static void heading(TextView view) {
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
    }

    private static void requireAction(Runnable action) {
        if (action == null) throw new IllegalArgumentException("Button action must not be null");
    }

    private static void requireLabel(CharSequence label) {
        if (label == null || TextUtils.getTrimmedLength(label) == 0) {
            throw new IllegalArgumentException("A non-empty visible label is required");
        }
    }

    private static void lightSystemBars(View decor) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(light, light);
            }
        }
    }

    private static View.AccessibilityDelegate buttonSemantics() {
        return new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                                                                     AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        };
    }

    private static final class ActionRow extends LinearLayout {
        ActionRow(Context context, View[] views) {
            super(context);
            setOrientation(HORIZONTAL);
            for (View view : views) addView(view);
            configure(false);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int available = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
                    ? getResources().getDisplayMetrics().widthPixels : MeasureSpec.getSize(widthSpec);
            available -= getPaddingLeft() + getPaddingRight();
            int required = 0;
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i).getVisibility() == GONE) continue;
                required += dp(getContext(), TOUCH_TARGET);
                // Match configure(): a visible child after index zero retains its start margin.
                if (i > 0) required += dp(getContext(), 8);
            }
            boolean vertical = required > available || (available < dp(getContext(), 350)
                    && getResources().getConfiguration().fontScale > 1.15f);
            if ((getOrientation() == VERTICAL) != vertical) configure(vertical);
            super.onMeasure(widthSpec, heightSpec);
        }

        private void configure(boolean vertical) {
            setOrientation(vertical ? VERTICAL : HORIZONTAL);
            for (int i = 0; i < getChildCount(); i++) {
                LinearLayout.LayoutParams params = vertical
                        ? new LinearLayout.LayoutParams(MATCH, WRAP)
                        : new LinearLayout.LayoutParams(0, WRAP, 1);
                if (i > 0) {
                    if (vertical) params.topMargin = dp(getContext(), 8);
                    else params.setMarginStart(dp(getContext(), 8));
                }
                getChildAt(i).setLayoutParams(params);
            }
        }
    }
}
