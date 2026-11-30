// SPDX-License-Identifier: Apache-2.0
package cn.jianui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.IdentityHashMap;
import java.util.Map;

/** Light v2.1 styling for native Views. All View operations run on the main thread. */
public final class ExpressiveUi {
    // Mirror values/colors_expressive.xml for both Java styling and XML theme overrides.
    public static final int PRIMARY_CONTAINER = 0xffdceaff;
    public static final int ON_PRIMARY_CONTAINER = 0xff163e70;
    public static final int SECONDARY_CONTAINER = 0xffdceef8;
    public static final int ON_SECONDARY_CONTAINER = 0xff226783;
    public static final int TERTIARY_CONTAINER = 0xffeae4fa;
    public static final int ON_TERTIARY_CONTAINER = 0xff624a99;

    public enum Tone {
        BLUE(PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER),
        ICE(SECONDARY_CONTAINER, ON_SECONDARY_CONTAINER),
        LAVENDER(TERTIARY_CONTAINER, ON_TERTIARY_CONTAINER),
        NEUTRAL(0xffeef4fc, JianUi.TEXT_PRIMARY),
        PRIMARY(JianUi.BRAND_STRONG, JianUi.ON_BRAND_STRONG);

        public final int container;
        public final int foreground;

        Tone(int container, int foreground) {
            this.container = container;
            this.foreground = foreground;
        }
    }

    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] PRESSED = {android.R.attr.state_pressed};
    private static final int[] CHECKED = {android.R.attr.state_checked};
    private static final int[] SELECTED = {android.R.attr.state_selected};
    private static final int[] ACTIVATED = {android.R.attr.state_activated};
    private static final int[] DEFAULT = {};
    private static final int STATUS_MS = 2_000;
    private static final int LEGACY_TOUCH_EXPLORATION_STATUS_MS = 4_000;
    private static final int STATUS_BG = 0xee27364a;
    // Only contains attached viewports with an active status. Timeout or detachment removes it.
    private static final Map<ViewGroup, Status> STATUSES = new IdentityHashMap<>();

    private ExpressiveUi() {}

    /** A new bounded state background; radius is in dp. */
    public static Drawable actionBackground(Context context, Tone tone, int radiusDp) {
        boolean primary = tone == Tone.PRIMARY;
        int edge = primary ? JianUi.ON_BRAND_STRONG : JianUi.BRAND_STRONG;
        int pressed = primary ? JianUi.PRIMARY_PRESSED : darken(tone.container);
        StateListDrawable fill = new StateListDrawable();
        fill.addState(DISABLED, JianUi.shape(context, JianUi.DISABLED_BG, radiusDp, 0));
        GradientDrawable focus = JianUi.shape(context, tone.container, radiusDp, 0);
        focus.setStroke(JianUi.dp(context, 2), edge);
        fill.addState(FOCUSED, focus);
        fill.addState(PRESSED, JianUi.shape(context, pressed, radiusDp, 0));
        for (int[] state : new int[][]{CHECKED, SELECTED, ACTIVATED}) {
            fill.addState(state, JianUi.shape(context, tone.container, radiusDp, edge));
        }
        fill.addState(DEFAULT, JianUi.shape(context, tone.container, radiusDp, 0));
        if (!ValueAnimator.areAnimatorsEnabled()) return fill;
        // A light ripple keeps the softer tone pairs readable over the pressed fill.
        int ripple = primary ? JianUi.PRIMARY_RIPPLE : 0x14ffffff;
        return new RippleDrawable(ColorStateList.valueOf(ripple), fill,
                JianUi.shape(context, Color.WHITE, radiusDp, 0));
    }

    /** Keeps padding, labels, listeners, and layout params. Use tokens alone for MDC widgets. */
    public static void styleAction(View action, Tone tone, int radiusDp) {
        Context context = action.getContext();
        boolean relative = action.isPaddingRelative();
        int start = relative ? action.getPaddingStart() : action.getPaddingLeft();
        int end = relative ? action.getPaddingEnd() : action.getPaddingRight();
        int top = action.getPaddingTop();
        int bottom = action.getPaddingBottom();
        action.setStateListAnimator(null);
        action.setElevation(0);
        action.setTranslationZ(0);
        action.setBackgroundTintList(null);
        action.setBackground(actionBackground(context, tone, radiusDp));
        if (relative) action.setPaddingRelative(start, top, end, bottom);
        else action.setPadding(start, top, end, bottom);
        int target = JianUi.dp(context, JianUi.TOUCH_TARGET);
        action.setMinimumWidth(Math.max(action.getMinimumWidth(), target));
        action.setMinimumHeight(Math.max(action.getMinimumHeight(), target));
        ColorStateList ink = new ColorStateList(new int[][]{DISABLED, DEFAULT},
                new int[]{JianUi.DISABLED_TEXT, tone.foreground});
        if (action instanceof TextView text) {
            text.setTextColor(ink);
            text.setCompoundDrawableTintList(ink);
        } else if (action instanceof ImageView icon) {
            icon.setImageTintList(ink);
        }
    }

    /**
     * Show a short status over an attached viewport whose bounds/padding exclude bars and IME.
     * Replaces the previous status in the same viewport. An empty message dismisses it.
     */
    public static void showStatus(ViewGroup viewport, CharSequence message) {
        if (message == null || TextUtils.getTrimmedLength(message) == 0) {
            dismissStatus(viewport);
            return;
        }
        if (!viewport.isAttachedToWindow() || !viewport.isShown()) return;
        Status status = STATUSES.get(viewport);
        if (status == null) {
            status = new Status(viewport);
            STATUSES.put(viewport, status);
        }
        status.show(message);
    }

    public static void dismissStatus(ViewGroup viewport) {
        Status status = STATUSES.remove(viewport);
        if (status != null) status.remove();
    }

    private static int darken(int color) {
        return Color.rgb(Color.red(color) * 96 / 100, Color.green(color) * 96 / 100,
                Color.blue(color) * 96 / 100);
    }

    private static final class Status implements ViewTreeObserver.OnPreDrawListener,
            View.OnAttachStateChangeListener {
        private final ViewGroup viewport;
        private final TextView label;
        private final ViewTreeObserver observer;
        private final AccessibilityManager accessibility;
        private final Runnable expire;
        private int lastWidth = -1;
        private int lastHeight = -1;
        private int lastLeft = -1;
        private int lastTop = -1;

        Status(ViewGroup viewport) {
            this.viewport = viewport;
            expire = () -> dismissStatus(viewport);
            Context context = viewport.getContext();
            accessibility = context.getSystemService(AccessibilityManager.class);
            label = JianUi.text(context, null, 13);
            label.setTextColor(Color.WHITE);
            label.setGravity(Gravity.CENTER);
            int horizontal = JianUi.dp(context, 16);
            int vertical = JianUi.dp(context, 10);
            label.setPadding(horizontal, vertical, horizontal, vertical);
            label.setBackground(JianUi.shape(context, STATUS_BG, 28, 0));
            label.setClickable(false);
            label.setFocusable(false);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setAlpha(ValueAnimator.areAnimatorsEnabled() ? 0f : 1f);
            viewport.getOverlay().add(label);
            viewport.addOnAttachStateChangeListener(this);
            observer = viewport.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        @SuppressWarnings("deprecation") // Overlay views cannot host an accessible live region.
        void show(CharSequence message) {
            if (!TextUtils.equals(label.getText(), message)) {
                label.setText(message);
                lastWidth = -1;
                if (accessibility != null && accessibility.isEnabled()) {
                    viewport.announceForAccessibility(message);
                }
            }
            position();
            if (!ValueAnimator.areAnimatorsEnabled()) {
                label.animate().cancel();
                label.setAlpha(1f);
            } else if (label.getAlpha() < 1f) {
                label.animate().alpha(1f).setDuration(150).start();
            }
            int timeout = STATUS_MS;
            if (accessibility != null) {
                if (Build.VERSION.SDK_INT >= 29) {
                    timeout = accessibility.getRecommendedTimeoutMillis(STATUS_MS,
                            AccessibilityManager.FLAG_CONTENT_TEXT);
                } else if (accessibility.isTouchExplorationEnabled()) {
                    timeout = LEGACY_TOUCH_EXPLORATION_STATUS_MS;
                }
            }
            viewport.removeCallbacks(expire);
            viewport.postDelayed(expire, timeout);
        }

        @Override public boolean onPreDraw() {
            position();
            return true;
        }

        private void position() {
            int left = viewport.getPaddingLeft();
            int top = viewport.getPaddingTop();
            int width = viewport.getWidth() - left - viewport.getPaddingRight();
            int height = viewport.getHeight() - top - viewport.getPaddingBottom();
            if (width == lastWidth && height == lastHeight && left == lastLeft && top == lastTop) return;
            lastWidth = width;
            lastHeight = height;
            lastLeft = left;
            lastTop = top;
            if (width <= 0 || height <= 0) {
                label.layout(0, 0, 0, 0);
                return;
            }
            int widthLimit = Math.min(Math.max(1, Math.round(width * 0.88f)),
                    JianUi.dp(viewport.getContext(), 480));
            label.measure(View.MeasureSpec.makeMeasureSpec(widthLimit, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST));
            int labelWidth = label.getMeasuredWidth();
            int labelHeight = label.getMeasuredHeight();
            int x = left + (width - labelWidth) / 2;
            int y = top + Math.max(0, Math.min(height - labelHeight,
                    Math.round(height * 0.75f) - labelHeight / 2));
            label.layout(x, y, x + labelWidth, y + labelHeight);
        }

        void remove() {
            viewport.removeCallbacks(expire);
            viewport.removeOnAttachStateChangeListener(this);
            if (observer.isAlive()) observer.removeOnPreDrawListener(this);
            else viewport.getViewTreeObserver().removeOnPreDrawListener(this);
            label.animate().cancel();
            viewport.getOverlay().remove(label);
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            dismissStatus(viewport);
        }
    }
}
