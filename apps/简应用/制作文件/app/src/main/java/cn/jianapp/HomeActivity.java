package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textview.MaterialTextView;

import java.util.ArrayList;
import java.util.List;

import cn.jianapp.common.R;

/** A graphical tool board; module availability is read on every return. */
public final class HomeActivity extends Activity {
    private List<String> sessionOrder;
    private long orderSession = -1;
    private List<String> displayedIds;
    private int displayedPrimarySlots;
    private ScrollView scroll;
    private int position;
    private android.widget.TextView moduleNotice;

    @Override public void onCreate(Bundle state) {
        setTheme(R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        if (state != null) {
            position = state.getInt("scroll", 0);
            sessionOrder = state.getStringArrayList("sessionOrder");
            if (sessionOrder != null) orderSession = state.getLong("orderSession", -1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        boolean newSession = orderSession != HomeUsage.session();
        if (newSession) {
            sessionOrder = HomeUsage.recent(this);
            if (orderSession >= 0) position = 0;
            orderSession = HomeUsage.session();
        }
        List<Tool> tools = mainTools();
        int primarySlots = tools.size();
        tools.addAll(extraTools(tools.stream().anyMatch(tool -> tool.id.equals("bili"))));
        tools.sort(java.util.Comparator.comparingInt(tool -> {
            int rank = sessionOrder.indexOf(tool.id);
            return rank < 0 ? Integer.MAX_VALUE : rank;
        }));
        List<String> ids = new ArrayList<>(tools.size());
        for (Tool tool : tools) ids.add(tool.id);
        // A trip to a tool should not detach every card or lose keyboard/TalkBack focus.
        if (primarySlots == displayedPrimarySlots && ids.equals(displayedIds)) {
            if (newSession) scroll.scrollTo(0, 0);
            return;
        }
        build(tools, primarySlots);
        displayedIds = ids;
        displayedPrimarySlots = primarySlots;
    }

    @Override protected void onPause() {
        if (scroll != null) position = scroll.getScrollY();
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            AppUpdatePrompt.check(this);
            ModuleUpdates.request(this, false, report -> {
                if (isDestroyed() || isFinishing() || moduleNotice == null) return;
                int count = report.offers().size();
                moduleNotice.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
                if (count != 0) moduleNotice.setText(count + " 个模块可更新  ›");
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("scroll", scroll == null ? position : scroll.getScrollY());
        if (sessionOrder != null) {
            state.putStringArrayList("sessionOrder", new ArrayList<>(sessionOrder));
            state.putLong("orderSession", orderSession);
        }
        super.onSaveInstanceState(state);
    }

    private void build(List<Tool> tools, int primarySlots) {
        ToolUi.window(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ToolUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPaddingRelative(dp(8), 0, dp(12), 0);
        moduleNotice = ToolUi.button(this, "模块更新",
                () -> startActivity(new Intent(this, ModuleManagerActivity.class).putExtra("showModuleUpdates", true)));
        moduleNotice.setVisibility(View.GONE);
        moduleNotice.setTextSize(14);
        moduleNotice.setSingleLine(true);
        actions.addView(moduleNotice, new LinearLayout.LayoutParams(-2, dp(48)));
        actions.addView(MaterialUi.iconAction(this, R.drawable.ic_m3_widgets, "模块管理器",
                () -> startActivity(new Intent(this, ModuleManagerActivity.class))), actionSize());
        actions.addView(MaterialUi.iconAction(this, R.drawable.ic_ui_settings, "设置",
                () -> startActivity(new Intent(this, JianSettingsActivity.class))), actionSize());
        root.addView(actions, new LinearLayout.LayoutParams(-1, dp(48)));

        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        root.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(24));
        pageScroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        addBrand(content);
        List<Tool> core = tools.subList(0, primarySlots);
        for (int i = 0; i < core.size(); i++) ToolUi.add(this, content, tile(core.get(i), false), i == 0 ? 12 : 7);
        List<Tool> extra = tools.subList(primarySlots, tools.size());
        if (!extra.isEmpty()) {
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setPadding(dp(12), dp(12), dp(12), dp(12));
            group.setBackground(ToolUi.shape(this, ToolUi.SURFACE_GROUP, 22, 0));
            section(group, "其他工具", 0);
            var config = getResources().getConfiguration();
            int available = Math.max(1, config.screenWidthDp - 56);
            int columns = Math.min(4, Math.max(2, (available + 8) / (config.fontScale >= 1.3f ? 96 : 72)));
            addExtras(group, extra, Math.min(columns, extra.size()));
            ToolUi.add(this, content, group, 14);
        }

        scroll = pageScroll;
        setContentView(root);
        pageScroll.post(() -> pageScroll.scrollTo(0, position));
    }

    private void section(LinearLayout parent, String label, int marginTop) {
        MaterialTextView title = new MaterialTextView(this);
        title.setText(label);
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        title.setTextColor(ToolUi.TEXT);
        title.setPadding(dp(2), 0, dp(2), dp(8));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        ToolUi.add(this, parent, title, marginTop);
    }

    private void addBrand(LinearLayout parent) {
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setGravity(Gravity.CENTER_HORIZONTAL);
        int markSize = dp(getResources().getConfiguration().screenHeightDp < 600 ? 64 : 88);
        brand.addView(JianV3.brand(this), new LinearLayout.LayoutParams(markSize, markSize));
        MaterialTextView title = new MaterialTextView(this);
        title.setText("简应用");
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineMedium);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        title.setTextColor(ToolUi.TEXT);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        brand.addView(title, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(brand, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addExtras(LinearLayout parent, List<Tool> tools, int columns) {
        for (int i = 0; i < tools.size(); i += columns) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            for (int j = 0; j < columns; j++) {
                View view = i + j < tools.size() ? tile(tools.get(i + j), true) : new View(this);
                row.addView(view, weighted(-1, 1, j == 0 ? 0 : 8));
            }
            ToolUi.add(this, parent, row, i == 0 ? 0 : 8);
        }
    }

    private MaterialCardView tile(Tool tool, boolean compact) {
        int ink = tool.ink;
        MaterialCardView card = MaterialUi.groupCard(this);
        card.setRadius(dp(compact ? 16 : 22));
        card.setCardBackgroundColor(tool.fill);
        card.setMinimumHeight(dp(compact ? 76 : 64));
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(tool.name);
        card.setTooltipText(tool.name);
        card.setRippleColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_focused}, new int[0]},
                new int[]{(ink & 0xffffff) | 0x2e000000, (ink & 0xffffff) | 0x1e000000}));
        card.setStrokeWidth(dp(2));
        card.setStrokeColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_focused}, new int[0]},
                new int[]{ink, android.graphics.Color.TRANSPARENT}));
        card.setOnClickListener(v -> tool.action.run());
        card.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v,
                    android.view.accessibility.AccessibilityNodeInfo node) {
                super.onInitializeAccessibilityNodeInfo(v, node);
                node.setClassName(android.widget.Button.class.getName());
            }
        });

        LinearLayout inside = new LinearLayout(this);
        inside.setOrientation(compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        inside.setBaselineAligned(false);
        inside.setGravity(compact ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        inside.setPaddingRelative(dp(compact ? 4 : 14), dp(8), dp(compact ? 4 : 10), dp(8));
        inside.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ImageView graphic = icon(tool.icon, ink);
        int iconSize = dp(compact ? 26 : 30);
        inside.addView(graphic, new LinearLayout.LayoutParams(iconSize, iconSize));
        TextView label = new MaterialTextView(this);
        label.setText(tool.name);
        label.setTextAppearance(compact ? com.google.android.material.R.style.TextAppearance_Material3_LabelLarge
                : com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        if (!compact) label.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        label.setTextColor(ToolUi.TEXT);
        label.setGravity(compact ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.START);
        if (compact) {
            ToolUi.add(this, inside, label, 6);
        } else {
            LinearLayout.LayoutParams text = new LinearLayout.LayoutParams(0, -2, 1f);
            text.setMarginStart(dp(13));
            inside.addView(label, text);
            var configuration = getResources().getConfiguration();
            int cubeSize = dp(configuration.screenWidthDp < 330 || configuration.fontScale >= 1.45f ? 34 : 49);
            inside.addView(JianV3.cube(this, ink, false), new LinearLayout.LayoutParams(cubeSize, cubeSize));
            inside.addView(icon(R.drawable.ic_ui_chevron_right, ink), new LinearLayout.LayoutParams(dp(22), dp(22)));
        }
        card.addView(inside, new android.widget.FrameLayout.LayoutParams(-1, -2));
        return card;
    }

    private ImageView icon(int id, int ink) {
        ImageView view = new ImageView(this);
        view.setImageResource(id);
        view.setImageTintList(ColorStateList.valueOf(ink));
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return view;
    }

    private LinearLayout.LayoutParams weighted(int height, float weight, int gapDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, height, weight);
        params.setMarginStart(dp(gapDp));
        return params;
    }

    private List<Tool> mainTools() {
        List<Tool> tools = new ArrayList<>();
        tools.add(new Tool("documents", R.drawable.ic_m3_description, "文档助手", JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK,
                () -> ViewerEntry.openPicker(this)));
        tools.add(new Tool("downloader", R.drawable.ic_m3_download, "下载器", JianV3.DOWNLOAD_FILL, JianV3.DOWNLOAD_INK,
                () -> cn.jianapp.downloader.Downloads.open(this)));
        tools.add(new Tool("files", R.drawable.ic_m3_folder, "文件管理器", JianV3.FILES_FILL, JianV3.FILES_INK,
                () -> FileManagerActivity.open(this)));
        addInstalled(tools, "apk", R.drawable.ic_ui_package, "安装包", JianV3.SYSTEM_FILL, JianV3.SYSTEM_INK);
        addInstalled(tools, "bili", R.drawable.ic_m3_smart_display, "B 站下载", JianV3.BILI_FILL, JianV3.BILI_INK);
        return tools;
    }

    private List<Tool> extraTools(boolean hasBili) {
        List<Tool> tools = new ArrayList<>();
        addInstalled(tools, "cloudshare", R.drawable.ic_ui_link, "网盘解析", JianV3.DOWNLOAD_FILL, JianV3.DOWNLOAD_INK);
        if (hasBili || ModuleDataStore.installed(this, "video")) {
            tools.add(new Tool("converter", R.drawable.ic_m3_video_file, "视频转换", JianV3.VIDEO_FILL, JianV3.VIDEO_INK,
                    () -> startActivity(new Intent(this, VideoConvertActivity.class))));
        }
        addInstalled(tools, "player", R.drawable.ic_m3_play_circle, "播放器", JianV3.VIDEO_FILL, JianV3.VIDEO_INK);
        return tools;
    }

    private void addInstalled(List<Tool> tools, String id, int icon, String name, int fill, int ink) {
        if (ModuleDataStore.installed(this, id)) {
            tools.add(new Tool(id, icon, name, fill, ink, () -> ModuleRegistry.open(this, id, null, null)));
        }
    }

    private LinearLayout.LayoutParams actionSize() {
        return new LinearLayout.LayoutParams(dp(48), dp(48));
    }

    private int dp(int value) { return ToolUi.dp(this, value); }

    private record Tool(String id, int icon, String name, int fill, int ink, Runnable action) { }
}
