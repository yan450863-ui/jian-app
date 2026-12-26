package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.NestedScrollView;
import cn.jianapp.viewer.R;
import cn.jianapp.viewer.core.ViewerFormat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Document hub for recent files, previews, document creation and local drafts. */
public final class FileWorkspaceActivity extends Activity {
    private static final int PICK = 831, PICK_FOLDER = 834, DISCOVERY_PAGE = 20, MAX_DISPLAYED = 120;

    private enum Format {
        MARKDOWN("Markdown", "md", R.drawable.viewer_m3_edit_document, JianV3.VIDEO_INK),
        TXT("TXT", "txt", R.drawable.viewer_m3_note_add, ToolUi.ICON_DEFAULT),
        CSV("CSV", "csv", R.drawable.viewer_m3_table_chart, Category.TABLE.ink),
        JSON("JSON", "json", R.drawable.viewer_m3_data_object, JianV3.VIDEO_INK),
        XML("XML", "xml", R.drawable.viewer_m3_code, JianV3.VIDEO_INK);

        final String label, extension;
        final int icon, ink;
        Format(String label, String extension, int icon, int ink) {
            this.label = label;
            this.extension = extension;
            this.icon = icon;
            this.ink = ink;
        }
    }

    private enum Category {
        WORD("Word", cn.jianapp.common.R.drawable.ic_m3_description, JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK),
        PDF("PDF", cn.jianapp.common.R.drawable.ic_m3_picture_as_pdf, 0xfffdecec, 0xffa42d40),
        TABLE("表格", R.drawable.viewer_m3_table_chart, 0xffdff2e6, 0xff216a45),
        SLIDES("PPT", cn.jianapp.common.R.drawable.ic_m3_smart_display, 0xffffedda, 0xff92501e),
        TEXT("文本", R.drawable.viewer_m3_code, JianV3.VIDEO_FILL, JianV3.VIDEO_INK),
        IMAGE("图片", cn.jianapp.common.R.drawable.ic_ui_image, JianV3.FILES_FILL, JianV3.FILES_INK),
        ALL("全部", cn.jianapp.common.R.drawable.ic_m3_widgets, ToolUi.SURFACE_GROUP, ToolUi.ICON_DEFAULT);

        final String label;
        final int icon, fill, ink;
        Category(String label, int icon, int fill, int ink) {
            this.label = label;
            this.icon = icon;
            this.fill = fill;
            this.ink = ink;
        }
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService discoveryWorker = Executors.newSingleThreadExecutor();
    private final EnumMap<Category, MaterialButton> categoryButtons = new EnumMap<>(Category.class);
    private final SharedPreferences.OnSharedPreferenceChangeListener historyListener = (prefs, key) -> refreshRecents();
    private final DateFormat dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    private LinearLayout root, newActions, categoryRows, fileRows, drafts, draftSection;
    private EditText search;
    private MaterialButton searchAction, discoveryAction, historyAction;
    private ScrollView scroll;
    private Category category = Category.ALL;
    private List<ViewerRecents.Entry> recents = Collections.emptyList();
    private ViewerLocalDocuments.Result discovered;
    private CancellationSignal discoverySignal;
    private boolean loading = true, discoveryFailed, showHistory;
    private int historyGeneration, draftGeneration, categoryColumns, discoveryLimit = DISCOVERY_PAGE;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ToolUi.window(this);
        root = vertical();
        root.setBackgroundColor(ToolUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            var ime = insets.getInsets(WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        buildHeader();
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = vertical();
        page.setPadding(dp(16), 0, dp(16), dp(20));
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        newActions = horizontal();
        MaterialButton open = mainAction("打开文档", R.drawable.viewer_m3_folder_open, true, this::pick);
        MaterialButton create = mainAction("新建文档", R.drawable.viewer_m3_note_add, false, this::showCreateSheet);
        var configuration = getResources().getConfiguration();
        if (configuration.screenWidthDp < 320 || configuration.fontScale >= 1.6f) {
            newActions.setOrientation(LinearLayout.VERTICAL);
            ToolUi.add(this, newActions, open, 0);
            ToolUi.add(this, newActions, create, 6);
        } else {
            newActions.addView(open, equalWidth(0));
            newActions.addView(create, equalWidth(8));
        }
        ToolUi.add(this, page, newActions, 0);

        if (saved != null) {
            int index = saved.getInt("category", Category.ALL.ordinal());
            if (index >= 0 && index < Category.values().length) category = Category.values()[index];
            showHistory = saved.getBoolean("showHistory");
        }
        LinearLayout listSwitch = horizontal();
        discoveryAction = listAction("近期文件", false);
        historyAction = listAction("最近打开", true);
        listSwitch.addView(discoveryAction, equalWidth(0));
        listSwitch.addView(historyAction, equalWidth(6));
        ToolUi.add(this, page, listSwitch, 14);
        updateListSwitch();
        categoryRows = vertical();
        ToolUi.add(this, page, categoryRows, 8);
        categoryRows.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) view.post(() -> addCategories(view.getWidth()));
        });
        addCategories(dp(Math.max(48, getResources().getConfiguration().screenWidthDp - 32)));
        MaterialCardView listCard = MaterialUi.groupCard(this);
        listCard.setCardBackgroundColor(ToolUi.SURFACE);
        fileRows = vertical();
        listCard.addView(fileRows, new MaterialCardView.LayoutParams(-1, -2));
        ToolUi.add(this, page, listCard, 10);
        draftSection = vertical();
        drafts = section(draftSection, "本机草稿", cn.jianapp.common.R.drawable.ic_m3_description, 0);
        ToolUi.add(this, page, draftSection, 16);
        setContentView(root);
        if (saved != null && saved.getBoolean("searchVisible")) {
            setSearchVisible(true, false);
            search.setText(saved.getString("query", ""));
        }
        renderFiles();
    }

    private void buildHeader() {
        LinearLayout header = horizontal();
        header.setPadding(dp(8), 0, dp(8), 0);
        header.setMinimumHeight(dp(56));
        header.addView(MaterialUi.iconAction(this, R.drawable.viewer_m3_arrow_back, "返回", this::onBackPressed), iconSize());
        View cube = JianV3.cube(this, JianV3.DOCUMENT_INK, true);
        cube.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(cube, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView title = ToolUi.text(this, "文档助手", 20);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, equalWidth(4));
        searchAction = MaterialUi.iconAction(this, AppIcons.resource("search"), "搜索文件名", () ->
                setSearchVisible(search.getVisibility() != View.VISIBLE, true));
        header.addView(searchAction, iconSize());
        MaterialButton more = MaterialUi.iconAction(this, AppIcons.resource("more"), "更多选项", () -> { });
        more.setOnClickListener(this::showWorkspaceMenu);
        header.addView(more, iconSize());
        ToolUi.add(this, root, header, 0);

        search = ToolUi.input(this, "搜索文件名");
        search.setSingleLine(true);
        search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        search.setVisibility(View.GONE);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                discoveryLimit = DISCOVERY_PAGE;
                renderFiles();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, -2);
        searchParams.setMargins(dp(16), dp(4), dp(16), dp(4));
        root.addView(search, searchParams);
    }

    private void addCategories(int width) {
        var configuration = getResources().getConfiguration();
        Category[] categories = showHistory ? Category.values() : new Category[]{Category.ALL, Category.PDF,
                Category.WORD, Category.TABLE, Category.SLIDES, Category.TEXT};
        int columns = Math.max(1, Math.min(categories.length, width / dp(configuration.fontScale >= 1.3f ? 68 : 48)));
        if (columns > 4 && columns < categories.length) columns = 4;
        if (columns == categoryColumns || isDestroyed()) return;
        categoryColumns = columns;
        categoryRows.removeAllViews();
        categoryButtons.clear();
        for (int offset = 0; offset < categories.length; offset += columns) {
            LinearLayout row = horizontal();
            for (int column = 0; column < columns; column++) {
                int index = offset + column;
                if (index >= categories.length) {
                    row.addView(new View(this), equalWidth(0));
                    continue;
                }
                Category item = categories[index];
                LinearLayout cell = vertical();
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, 0, 0, dp(2));
                MaterialButton button = categoryIcon(item);
                cell.addView(button, iconSize());
                TextView label = ToolUi.text(this, item.label, 12);
                label.setGravity(Gravity.CENTER);
                label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                ToolUi.add(this, cell, label, 2);
                row.addView(cell, equalWidth(0));
                categoryButtons.put(item, button);
                // The cell includes the label, while accessibility exposes one action on its icon.
                cell.setOnClickListener(view -> select(item));
                cell.setFocusable(false);
                cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            ToolUi.add(this, categoryRows, row, offset == 0 ? 0 : 6);
        }
        select(category);
    }

    private MaterialButton categoryIcon(Category item) {
        MaterialButton button = MaterialUi.iconAction(this, item.icon, item.label, () -> select(item));
        button.setBackgroundTintList(ColorStateList.valueOf(item.fill));
        button.setIconTint(ColorStateList.valueOf(item.ink));
        button.setStrokeWidth(dp(2));
        button.setStrokeColor(new ColorStateList(new int[][]{{android.R.attr.state_focused},
                {android.R.attr.state_selected}, {}},
                new int[]{ToolUi.BRAND_STRONG, item.ink, Color.TRANSPARENT}));
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
                info.setSelected(view.isSelected());
            }
        });
        return button;
    }

    private void select(Category item) {
        if (category != item) discoveryLimit = DISCOVERY_PAGE;
        category = item;
        categoryButtons.forEach((kind, button) -> button.setSelected(kind == item));
        renderFiles();
    }

    private MaterialButton listAction(String label, boolean history) {
        MaterialButton action = ViewerButtons.action(this, label, false, () -> {
            if (history == showHistory) return;
            showHistory = history;
            updateListSwitch();
            scroll.scrollTo(0, 0);
        });
        action.setAllCaps(false);
        action.setSingleLine(false);
        action.setInsetTop(0);
        action.setInsetBottom(0);
        action.setBackgroundTintList(new ColorStateList(new int[][]{{android.R.attr.state_selected}, {}},
                new int[]{JianV3.DOCUMENT_FILL, ToolUi.SURFACE}));
        action.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_selected}, {}},
                new int[]{JianV3.DOCUMENT_INK, ToolUi.TEXT_SECONDARY}));
        action.setStrokeWidth(dp(1));
        action.setStrokeColor(new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}},
                new int[]{ToolUi.BRAND_STRONG, ToolUi.OUTLINE_SUBTLE}));
        return action;
    }

    private void updateListSwitch() {
        discoveryAction.setSelected(!showHistory);
        historyAction.setSelected(showHistory);
        if (!showHistory && category == Category.IMAGE) category = Category.ALL;
        if (categoryRows != null) {
            categoryColumns = 0;
            addCategories(categoryRows.getWidth());
        }
    }

    private void setSearchVisible(boolean visible, boolean showKeyboard) {
        search.setVisibility(visible ? View.VISIBLE : View.GONE);
        String action = visible ? "关闭文件搜索" : "搜索文件名";
        searchAction.setContentDescription(action);
        searchAction.setTooltipText(action);
        newActions.setVisibility(visible ? View.GONE : View.VISIBLE);
        draftSection.setVisibility(visible ? View.GONE : View.VISIBLE);
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (!visible) {
            if (manager != null) manager.hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.clearFocus();
            search.setText("");
        } else if (showKeyboard) {
            search.requestFocus();
            if (manager != null) search.post(() -> manager.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT));
        }
        scroll.smoothScrollTo(0, 0);
        renderFiles();
    }

    private LinearLayout section(LinearLayout parent, String label, int icon, int gap) {
        MaterialCardView card = MaterialUi.groupCard(this);
        card.setCardBackgroundColor(ToolUi.SURFACE);
        LinearLayout rows = vertical();
        LinearLayout heading = horizontal();
        heading.setPadding(dp(14), dp(10), dp(14), dp(6));
        heading.addView(image(icon, ToolUi.ICON_DEFAULT), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = ToolUi.text(this, label, 16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        heading.addView(title, equalWidth(8));
        ToolUi.add(this, rows, heading, 0);
        LinearLayout content = vertical();
        ToolUi.add(this, rows, content, 0);
        card.addView(rows, new MaterialCardView.LayoutParams(-1, -2));
        ToolUi.add(this, parent, card, gap);
        return content;
    }

    private void renderFiles() {
        if (fileRows == null) return;
        fileRows.removeAllViews();
        String query = search.getVisibility() == View.VISIBLE
                ? search.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        boolean filtered = !query.isEmpty() || category != Category.ALL;
        if (showHistory) {
            for (ViewerRecents.Entry entry : recents) {
                Category kind = kindOf(entry.name(), entry.mime());
                if (matches(entry.name(), kind, query))
                    addFileRow(fileRow(entry.name(), kind, details(entry.size(), entry.opened(), ""),
                            () -> openRecent(entry), anchor -> showRecentMenu(anchor, entry)));
            }
            if (fileRows.getChildCount() == 0) message(fileRows, loading ? "正在读取最近记录…"
                    : filtered ? "没有匹配的打开记录。" : "打开过且仍可访问的文档会显示在这里。");
            return;
        }
        if (discovered == null) {
            message(fileRows, discoveryFailed ? "暂时无法读取近期文件。" : "正在查找近期文件…");
            if (discoveryFailed) addListAction("重新查找", this::refreshDiscovery);
            return;
        }
        boolean noSource = !discovered.publicAccess() && !discovered.folderReadable();
        if (noSource) {
            if (discovered.hasFolder()) message(fileRows, "所选文件夹暂不可读，请重新选择。");
            message(fileRows, Build.VERSION.SDK_INT >= 30
                    ? "开启系统的「所有文件访问」后，可自动查找手机的下载和文档目录。也可以只授权一个文件夹。"
                    : "选择一个文件夹，进入这里时会自动查找近期文档。");
            if (Build.VERSION.SDK_INT >= 30) addListAction("授权查找下载和文档", this::openPublicAccessSettings);
            addListAction("选择查找文件夹", this::pickDiscoveryFolder);
            return;
        }
        int shown = 0;
        for (ViewerLocalDocuments.Entry entry : discovered.files()) {
            Category kind = kindOf(entry.name(), entry.mime());
            if (!matches(entry.name(), kind, query)) continue;
            if (shown >= discoveryLimit) {
                if (discoveryLimit < MAX_DISPLAYED) {
                    addListAction("显示更多文件", () -> {
                        discoveryLimit += DISCOVERY_PAGE;
                        renderFiles();
                    });
                } else message(fileRows, "已显示前 120 份文件，可按文件名缩小范围。");
                break;
            }
            addFileRow(fileRow(entry.name(), kind, details(entry.size(), entry.modified(), entry.folder()),
                    () -> openDocument(entry.uri(), entry.mime()), null));
            shown++;
        }
        if (shown == 0) message(fileRows, filtered ? "没有匹配的文档。" : "可访问的文件夹里暂无可预览的文档。");
        if (discovered.hasFolder() && !discovered.folderReadable()) {
            message(fileRows, "所选文件夹暂不可读。");
            addListAction("重新选择文件夹", this::pickDiscoveryFolder);
        } else if (discovered.incomplete()) {
            message(fileRows, "部分目录未完整读取。可单独选择一个文件夹查看。");
        }
    }

    private boolean matches(String name, Category kind, String query) {
        return (category == Category.ALL || category == kind) && name.toLowerCase(Locale.ROOT).contains(query);
    }

    private String details(long size, long time, String folder) {
        String detail = time > 0 ? dateFormat.format(new Date(time)) : "";
        if (size >= 0) detail = Formatter.formatShortFileSize(this, size) + (detail.isEmpty() ? "" : " · " + detail);
        return folder.isEmpty() ? detail : folder + (detail.isEmpty() ? "" : " · " + detail);
    }

    private void addListAction(String label, Runnable action) {
        MaterialButton button = ViewerButtons.action(this, label, false, action);
        button.setAllCaps(false);
        button.setSingleLine(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(12), 0, dp(12), dp(8));
        fileRows.addView(button, params);
    }

    private void addFileRow(View row) {
        if (fileRows.getChildCount() != 0) addDivider(fileRows);
        ToolUi.add(this, fileRows, row, 0);
    }

    private View fileRow(String name, Category kind, String detail, Runnable open, View.OnClickListener menu) {
        LinearLayout row = horizontal();
        row.setPadding(dp(12), 0, dp(menu == null ? 12 : 4), 0);
        LinearLayout info = horizontal();
        info.setMinimumHeight(dp(56));
        info.setPadding(0, dp(6), dp(4), dp(6));
        boolean plainText = kind == Category.TEXT && name.toLowerCase(Locale.ROOT).endsWith(".txt");
        ImageView icon = image(plainText ? cn.jianapp.common.R.drawable.ic_m3_description : kind.icon,
                plainText ? ToolUi.ICON_DEFAULT : kind.ink);
        icon.setBackground(ToolUi.shape(this, plainText ? ToolUi.SURFACE_GROUP : kind.fill, 12, 0));
        icon.setPadding(dp(8), dp(8), dp(8), dp(8));
        info.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout labels = vertical();
        TextView title = ToolUi.text(this, name, 15);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        ToolUi.add(this, labels, title, 0);
        if (!detail.isEmpty()) {
            TextView subtitle = ToolUi.subtitle(this, detail);
            subtitle.setMaxLines(2);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            ToolUi.add(this, labels, subtitle, 2);
        }
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        info.addView(labels, equalWidth(10));
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_focused},
                ToolUi.shape(this, ToolUi.SURFACE_GROUP, 8, ToolUi.OUTLINE_INTERACTIVE));
        surface.addState(new int[]{}, ToolUi.shape(this, Color.TRANSPARENT, 8, 0));
        Drawable mask = ToolUi.shape(this, Color.WHITE, 8, 0);
        info.setBackground(new RippleDrawable(ColorStateList.valueOf(ToolUi.PRESSED), surface, mask));
        info.setContentDescription(detail.isEmpty() ? name : name + "，" + detail);
        info.setFocusable(true);
        info.setOnClickListener(view -> open.run());
        info.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo node) {
                super.onInitializeAccessibilityNodeInfo(view, node);
                node.setClassName(Button.class.getName());
            }
        });
        row.addView(info, equalWidth(0));
        if (menu != null) {
            MaterialButton more = MaterialUi.iconAction(this, AppIcons.resource("more"), name + "，更多操作", () -> { });
            more.setOnClickListener(menu);
            row.addView(more, iconSize());
        }
        return row;
    }

    private static Category kindOf(String filename, String type) {
        String name = filename.toLowerCase(Locale.ROOT);
        String mime = type == null ? "" : type.toLowerCase(Locale.ROOT);
        ViewerFormat format = ViewerFormat.detect(name, mime);
        if (format == ViewerFormat.PDF) return Category.PDF;
        if (format == ViewerFormat.IMAGE) return Category.IMAGE;
        if (name.endsWith(".csv") || name.endsWith(".tsv") || name.endsWith(".xlsx") || name.endsWith(".ods")
                || mime.contains("spreadsheet") || mime.equals("text/csv") || mime.equals("text/tab-separated-values")) return Category.TABLE;
        if (name.endsWith(".pptx") || name.endsWith(".odp") || mime.contains("presentation")) return Category.SLIDES;
        if (name.endsWith(".docx") || name.endsWith(".odt") || mime.contains("wordprocessing")
                || mime.contains("opendocument.text")) return Category.WORD;
        return format.isText() ? Category.TEXT : Category.ALL;
    }

    private void showWorkspaceMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 4, 0, "选择查找文件夹");
        if (Build.VERSION.SDK_INT >= 30 && !ViewerLocalDocuments.hasPublicAccess(this))
            menu.getMenu().add(0, 7, 1, "授权查找下载和文档");
        menu.getMenu().add(0, 5, 2, "重新查找近期文件");
        if (ViewerLocalDocuments.selectedFolder(this) != null)
            menu.getMenu().add(0, 6, 3, "停止查找所选文件夹");
        menu.getMenu().add(0, 1, 4, "继续 Markdown 工作区");
        menu.getMenu().add(0, 2, 5, "格式支持");
        menu.getMenu().add(0, 3, 6, "清理失效的打开记录");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1 -> resumeMarkdown();
                case 2 -> formats();
                case 3 -> worker.execute(() -> {
                    int removed = ViewerRecents.clearRevoked(getApplicationContext());
                    runOnUiThread(() -> {
                        if (!isDestroyed()) Toast.makeText(this, removed == 0 ? "没有已失效的授权记录。"
                                : "已移除 " + removed + " 条记录，文件未改变。", Toast.LENGTH_SHORT).show();
                    });
                });
                case 4 -> pickDiscoveryFolder();
                case 5 -> resetDiscoveryView();
                case 6 -> {
                    ViewerLocalDocuments.forgetFolder(this);
                    resetDiscoveryView();
                }
                case 7 -> openPublicAccessSettings();
                default -> { return false; }
            }
            return true;
        });
        menu.show();
    }

    private void showRecentMenu(View anchor, ViewerRecents.Entry entry) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "移除记录");
        menu.setOnMenuItemClickListener(item -> {
            worker.execute(() -> ViewerRecents.remove(getApplicationContext(), entry.uri()));
            return true;
        });
        menu.show();
    }

    private void openRecent(ViewerRecents.Entry entry) {
        if (!ViewerRecents.hasGrant(this, entry.uri())) {
            worker.execute(() -> ViewerRecents.remove(getApplicationContext(), entry.uri()));
            new MaterialAlertDialogBuilder(this).setTitle("文档访问已失效")
                    .setMessage("请重新选择文档以授予读取权限。")
                    .setNegativeButton("取消", null).setPositiveButton("选择文档", (dialog, which) -> pick()).show();
            return;
        }
        openDocument(entry.uri(), entry.mime());
    }

    private void openDocument(Uri uri, String mime) {
        try { ViewerEntry.open(this, uri, mime); }
        catch (SecurityException | ActivityNotFoundException failure) {
            ToolUi.error(this, "无法打开此文档，请重新选择文件或检查读取权限。");
            refreshRecents();
            refreshDiscovery();
        }
    }

    private void showCreateSheet() {
        Rect visible = new Rect();
        root.getWindowVisibleDisplayFrame(visible);
        int availableHeight = visible.height() > 0 ? visible.height() : root.getHeight();
        if (availableHeight <= 0) availableHeight = dp(getResources().getConfiguration().screenHeightDp);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        NestedScrollView scroller = new NestedScrollView(this);
        LinearLayout panel = vertical();
        panel.setPadding(dp(14), dp(8), dp(14), dp(12));
        View handle = new View(this);
        handle.setBackground(ToolUi.shape(this, ToolUi.OUTLINE_INTERACTIVE, 2, 0));
        LinearLayout.LayoutParams handleSize = new LinearLayout.LayoutParams(dp(32), dp(4));
        handleSize.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(handle, handleSize);
        TextView heading = ToolUi.text(this, "新建文档", 18);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setPadding(dp(12), dp(8), dp(8), 0);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        ToolUi.add(this, panel, heading, 0);
        Format[] supported = Format.values();
        var config = getResources().getConfiguration();
        int columns = config.screenWidthDp >= (config.fontScale >= 1.3f ? 460 : 340) ? 2 : 1;
        for (int first = 0; first < supported.length; first += columns) {
            LinearLayout row = horizontal();
            for (int column = 0; column < columns; column++) {
                int index = first + column;
                if (index >= supported.length) {
                    row.addView(new View(this), equalWidth(0));
                    continue;
                }
                Format format = supported[index];
                MaterialButton choice = MaterialUi.groupRow(this, format.icon, format.label, () -> {
                    dialog.dismiss();
                    createDocument(format);
                });
                choice.setIconTint(ColorStateList.valueOf(format.ink));
                row.addView(choice, equalWidth(0));
            }
            ToolUi.add(this, panel, row, 0);
        }
        scroller.addView(panel);
        dialog.setContentView(scroller);
        dialog.getBehavior().setMaxHeight(Math.round(availableHeight * 0.86f));
        dialog.getBehavior().setPeekHeight(Math.round(availableHeight * 0.40f));
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_COLLAPSED);
        dialog.show();
    }

    private void createDocument(Format format) {
        if (format == Format.MARKDOWN) ViewerDocuments.markdown(this, null, null);
        else startActivity(TextEditorActivity.create(this, format.extension));
    }

    private void pick() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK);
        } catch (ActivityNotFoundException | SecurityException failure) {
            ToolUi.error(this, "未找到系统文件选择器，请从文件管理器使用“其他应用打开”。");
        }
    }

    private void openPublicAccessSettings() {
        if (Build.VERSION.SDK_INT < 30) return;
        if (ViewerLocalDocuments.hasPublicAccess(this)) { resetDiscoveryView(); return; }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
            catch (ActivityNotFoundException | SecurityException noSettings) {
                ToolUi.error(this, "请在系统设置的特殊应用权限中开启「所有文件访问」，或在这里选择一个文件夹。");
            }
        }
    }

    private void pickDiscoveryFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, PICK_FOLDER); }
        catch (ActivityNotFoundException | SecurityException failure) {
            ToolUi.error(this, "未找到系统文件夹选择器，仍可用“打开文档”选取单个文件。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == PICK_FOLDER) {
            if (ViewerLocalDocuments.selectFolder(this, data)) resetDiscoveryView();
            else ToolUi.error(this, "无法保留此文件夹的读取权限。请选择另一个文件夹，或打开单个文档。");
            return;
        }
        if (request != PICK) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        Intent preview = ViewerEntry.intent(this, uri, data.getType());
        preview.putExtra(ViewerEntry.EXTRA_PERSIST_PICKER_READ, ViewerRecents.persistablePickerResult(data));
        startActivity(preview);
    }

    private void resumeMarkdown() {
        if (!ViewerDocuments.supported(this)) { ViewerDocuments.markdown(this, null, null); return; }
        ModuleRegistry.open(this, "documents", null, null);
    }

    private void formats() {
        new MaterialAlertDialogBuilder(this).setTitle("格式支持")
                .setMessage("可阅读\nTXT、日志、CSV/TSV、JSON、XML、YAML、常见代码；UTF-8 或带 BOM 的 UTF-16。大文本流式分页。\n\n可新建与编辑\nTXT、CSV、JSON、XML、MD；文本编辑最多 1 MiB / 20 万字符，保存为 UTF-8。CSV 为文本编辑，不提供电子表格计算；JSON/XML 不执行内容。\n\nMarkdown\n源码阅读始终可用；文档数据包可用时支持原有排版编辑及工作区。\n\n图片 / PDF\n系统支持的图片格式、静态帧、EXIF 方向；PDF 按页显示。Android 15 及以上可复制有文字层的当前页，或另存文字副本。最大 128 MiB，图片缩采样。\n\n压缩包\nZIP/JAR/APK 与标准 USTAR TAR/TAR.GZ 目录，不解压；最多 2000 条，展开声明 512 MiB，压缩比 100:1。\n\n安全源码\nHTML/SVG 只显示源码，不运行脚本，不加载外部资源。\n\n办公文档\n" + ViewerExtensions.officeDescription() + "\n复制或编辑提取的文字，每次最多 20 万字符。另存 TXT 或 Markdown 副本，原文件保持不变。\n\n暂不提供\nOffice 新建/完整排版编辑、RAR/7z、加密 PDF、非 UTF 编码自动转换。")
                .setPositiveButton("知道了", null).show();
    }

    @Override protected void onStart() {
        super.onStart();
        ViewerRecents.preferences(this).registerOnSharedPreferenceChangeListener(historyListener);
    }

    @Override protected void onPause() {
        cancelDiscovery();
        super.onPause();
    }

    @Override protected void onStop() {
        ViewerRecents.preferences(this).unregisterOnSharedPreferenceChangeListener(historyListener);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshRecents();
        if (discoverySignal == null) refreshDiscovery();
        int token = ++draftGeneration;
        worker.execute(() -> {
            try {
                List<TextDraftStore.DraftSummary> items = TextDraftStore.list(this);
                runOnUiThread(() -> {
                    if (isDestroyed() || token != draftGeneration) return;
                    drafts.removeAllViews();
                    if (items.isEmpty()) message(drafts, "暂无文本草稿");
                    for (TextDraftStore.DraftSummary item : items) {
                        String label = item.name + "\n" + dateFormat.format(new Date(item.updatedAt));
                        ToolUi.add(this, drafts, MaterialUi.groupRow(this, cn.jianapp.common.R.drawable.ic_m3_description,
                                label, () -> startActivity(TextEditorActivity.resume(this, item.id))), 0);
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isDestroyed() || token != draftGeneration) return;
                    drafts.removeAllViews();
                    message(drafts, "暂时无法读取草稿列表。");
                });
            }
        });
    }

    private void refreshRecents() {
        if (isDestroyed() || isFinishing()) return;
        int token = ++historyGeneration;
        worker.execute(() -> {
            List<ViewerRecents.Entry> current = ViewerRecents.list(getApplicationContext());
            runOnUiThread(() -> {
                if (isDestroyed() || token != historyGeneration) return;
                recents = current;
                loading = false;
                if (showHistory) renderFiles();
            });
        });
    }

    private void resetDiscoveryView() {
        showHistory = false;
        discovered = null;
        discoveryFailed = false;
        discoveryLimit = DISCOVERY_PAGE;
        updateListSwitch();
        scroll.scrollTo(0, 0);
        refreshDiscovery();
    }

    private void refreshDiscovery() {
        cancelDiscovery();
        if (isDestroyed() || isFinishing()) return;
        CancellationSignal signal = new CancellationSignal();
        discoverySignal = signal;
        discoveryWorker.execute(() -> {
            ViewerLocalDocuments.Result current;
            try { current = ViewerLocalDocuments.scan(getApplicationContext(), signal); }
            catch (OperationCanceledException cancelled) { return; }
            catch (RuntimeException unavailable) { current = null; }
            ViewerLocalDocuments.Result result = current;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || discoverySignal != signal) return;
                discoverySignal = null;
                boolean changed = discoveryFailed != (result == null) || !java.util.Objects.equals(discovered, result);
                discovered = result;
                discoveryFailed = result == null;
                if (!showHistory && changed) renderFiles();
            });
        });
    }

    private void cancelDiscovery() {
        if (discoverySignal != null) {
            CancellationSignal active = discoverySignal;
            discoverySignal = null;
            active.cancel();
        }
    }

    @Override public void onBackPressed() {
        if (search.getVisibility() == View.VISIBLE) setSearchVisible(false, false);
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("category", category.ordinal());
        state.putBoolean("showHistory", showHistory);
        state.putBoolean("searchVisible", search.getVisibility() == View.VISIBLE);
        state.putString("query", search.getText().toString());
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        historyGeneration++;
        draftGeneration++;
        cancelDiscovery();
        discoveryWorker.shutdownNow();
        worker.shutdown();
        super.onDestroy();
    }

    private MaterialButton mainAction(String label, int icon, boolean primary, Runnable click) {
        MaterialButton action = ViewerButtons.action(this, label, primary, icon, click);
        action.setMinHeight(dp(52));
        action.setSingleLine(false);
        action.setInsetTop(0);
        action.setInsetBottom(0);
        return action;
    }

    private ImageView image(int resource, int color) {
        ImageView image = new ImageView(this);
        image.setImageResource(resource);
        image.setImageTintList(ColorStateList.valueOf(color));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void message(LinearLayout container, String message) {
        TextView text = ToolUi.subtitle(this, message);
        text.setPadding(dp(14), dp(10), dp(14), dp(14));
        ToolUi.add(this, container, text, 0);
    }

    private void addDivider(LinearLayout container) {
        View divider = new View(this);
        divider.setBackgroundColor(ToolUi.OUTLINE_SUBTLE);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(1));
        size.setMargins(dp(12), 0, dp(12), 0);
        container.addView(divider, size);
    }

    private LinearLayout horizontal() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        return row;
    }

    private LinearLayout vertical() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout.LayoutParams equalWidth(int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(dp(gap));
        return params;
    }

    private LinearLayout.LayoutParams iconSize() { return new LinearLayout.LayoutParams(dp(48), dp(48)); }
    private int dp(int value) { return ToolUi.dp(this, value); }
}
