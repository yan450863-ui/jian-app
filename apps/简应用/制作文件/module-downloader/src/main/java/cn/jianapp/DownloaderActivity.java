package cn.jianapp;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import cn.jianapp.downloader.DownloadTask;
import cn.jianapp.downloader.Downloads;
import cn.jianui.JianUi;

/** Task queue UI. Only Downloads owns task mutations, scheduling and persistence. */
public final class DownloaderActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 7311;
    private enum Filter {
        ALL("全部"), ACTIVE("下载中"), COMPLETE("已完成"), ERROR("错误");
        final String label;
        Filter(String label) { this.label = label; }
        boolean matches(DownloadTask t) {
            return switch (this) {
                case ALL -> true;
                case ACTIVE -> t.active() || t.state == DownloadTask.State.PAUSED;
                case COMPLETE -> t.state == DownloadTask.State.COMPLETED;
                case ERROR -> t.state == DownloadTask.State.FAILED;
            };
        }
    }
    private enum Sort {
        NEWEST("最新创建"), OLDEST("最早创建"), NAME("文件名顺序");
        final String label;
        Sort(String label) { this.label = label; }
    }
    private enum Command {
        OPEN("打开"), DETAILS("任务详情"), CONVERT("转 MP4"), EXPORT("另存为"),
        PAUSE("暂停"), RESUME("继续"), RETRY("重试"), CANCEL("取消并清理"), REMOVE("删除本地下载");
        final String label;
        Command(String label) { this.label = label; }
        boolean applies(DownloadTask t) {
            return switch (this) {
                case PAUSE -> t.active();
                case RESUME -> t.state == DownloadTask.State.PAUSED;
                case RETRY -> t.retryable && (t.state == DownloadTask.State.FAILED || t.state == DownloadTask.State.CANCELLED);
                case CANCEL -> t.active() || t.state == DownloadTask.State.PAUSED || t.state == DownloadTask.State.FAILED;
                case REMOVE -> !t.active();
                default -> false;
            };
        }
    }
    private static final Command[] TASK_MUTATIONS = {Command.PAUSE, Command.RESUME, Command.RETRY, Command.CANCEL, Command.REMOVE};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = () -> refreshAndSchedule(true);
    private final Map<String, TaskRow> rows = new LinkedHashMap<>();
    private final Map<Filter, MaterialButton> chips = new EnumMap<>(Filter.class);
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private List<DownloadTask> snapshots = Collections.emptyList(), visible = Collections.emptyList();
    private String storageError = "";
    private Filter filter = Filter.ALL;
    private Sort sort = Sort.NEWEST;
    private Context theme;
    private LinearLayout normalBar, selectionBar, list;
    private ScrollView scroll;
    private View empty;
    private TextView warning, emptyLabel, selectedCount, pageTitle;
    private EditText search;
    private MaterialButton sortButton, more, batch, selectAll, searchButton, closeSearchButton;
    private MaterialButtonToggleGroup filters;
    private FloatingActionButton fab;
    private DownloadCreateSheet sheet;
    private boolean resumed, permissionRequested, searchOpen, applyingBatch;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            filter = readEnum(Filter.class, state.getString("filter"), Filter.ALL);
            sort = readEnum(Sort.class, state.getString("sort"), Sort.NEWEST);
            searchOpen = state.getBoolean("searchOpen");
        }
        theme = DownloadUi.theme(this);
        buildUi();
        updateChrome();
    }

    private static <T extends Enum<T>> T readEnum(Class<T> type, String value, T fallback) {
        if (value != null) try { return Enum.valueOf(type, value); } catch (IllegalArgumentException ignored) { }
        return fallback;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("filter", filter.name());
        state.putString("sort", sort.name());
        state.putBoolean("searchOpen", searchOpen);
        // A search can contain sensitive names; restore only the search mode.
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!applyingBatch) {
            try { downloads().ensureService(); }
            catch (RuntimeException unavailable) { toast("后台下载服务暂不可用"); }
            refreshAndSchedule();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        main.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (sheet != null) sheet.dismiss();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { back(); }

    private void back() {
        if (!selected.isEmpty()) { selected.clear(); render(); }
        else if (searchOpen) closeSearch();
        else finish();
    }

    private void buildUi() {
        LinearLayout root = JianUi.root(this);
        root.setBackgroundColor(ToolUi.BACKGROUND);
        root.setFocusableInTouchMode(true);
        normalBar = toolbar();
        normalBar.addView(icon("back", "返回", this::back), target());
        pageTitle = heading("下载器");
        normalBar.addView(pageTitle, new LinearLayout.LayoutParams(0, -2, 1));
        search = ToolUi.input(this, "搜索文件名");
        search.setSingleLine(true);
        search.setMinimumHeight(dp(48));
        search.setSaveEnabled(false);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard(); return true;
        });
        normalBar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        searchButton = icon("search", "搜索", () -> {
            searchOpen = true;
            updateChrome();
            search.requestFocus();
            search.post(() -> { if (searchOpen && search.hasFocus())
                getSystemService(InputMethodManager.class).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT); });
        });
        normalBar.addView(searchButton, target());
        closeSearchButton = icon("close", "关闭搜索", this::closeSearch);
        normalBar.addView(closeSearchButton, target());
        sortButton = icon("ordered_list", "排序任务", this::showSort);
        normalBar.addView(sortButton, target());
        more = icon("more", "更多", this::showMore);
        normalBar.addView(more, target());
        root.addView(normalBar, new LinearLayout.LayoutParams(-1, -2));

        selectionBar = toolbar();
        selectionBar.setBackgroundColor(JianV3.DOWNLOAD_FILL);
        selectionBar.addView(icon("close", "退出多选", this::back), target());
        selectedCount = heading("");
        selectedCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        selectionBar.addView(selectedCount, new LinearLayout.LayoutParams(0, -2, 1));
        selectAll = icon("check_circle", "全选当前结果", this::toggleAll);
        selectionBar.addView(selectAll, target());
        batch = icon("more", "批量操作", this::showBatch);
        selectionBar.addView(batch, target());
        root.addView(selectionBar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(buildFilters(), new LinearLayout.LayoutParams(-1, -2));

        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(12), dp(4), dp(12), dp(84));
        scroll.setVerticalScrollBarEnabled(false);
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        warning = ToolUi.subtitle(this, "");
        warning.setTextColor(ToolUi.ERROR);
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        warning.setVisibility(View.GONE);
        ToolUi.add(this, content, warning, 0);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(ToolUi.shape(this, ToolUi.SURFACE, JianUi.GROUP_RADIUS, 0));
        list.setClipToOutline(true);
        ToolUi.add(this, content, list, 0);
        LinearLayout emptyState = new LinearLayout(this);
        emptyState.setOrientation(LinearLayout.VERTICAL);
        emptyState.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyState.setPadding(dp(12), dp(34), dp(12), dp(16));
        emptyState.addView(JianV3.cube(this, JianV3.DOWNLOAD_INK, false),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        emptyLabel = ToolUi.subtitle(this, "");
        emptyLabel.setGravity(Gravity.CENTER);
        ToolUi.add(this, emptyState, emptyLabel, 8);
        empty = emptyState;
        ToolUi.add(this, content, empty, 0);

        fab = new FloatingActionButton(theme);
        fab.setSize(FloatingActionButton.SIZE_NORMAL);
        fab.setImageResource(AppIcons.resource("add"));
        fab.setImageTintList(ColorStateList.valueOf(ToolUi.ON_BRAND_STRONG));
        fab.setBackgroundTintList(ColorStateList.valueOf(JianV3.DOWNLOAD_INK));
        fab.setContentDescription("新建下载");
        fab.setTooltipText("新建下载");
        fab.setOnClickListener(v -> showCreate());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        params.setMarginEnd(dp(20)); params.bottomMargin = dp(20);
        body.addView(fab, params);
        setContentView(root);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render(); scroll.scrollTo(0, 0); }
            @Override public void afterTextChanged(Editable s) { }
        });
    }

    private HorizontalScrollView buildFilters() {
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        scroller.setPadding(dp(12), 0, dp(12), 0);
        filters = new MaterialButtonToggleGroup(theme);
        filters.setSingleSelection(true);
        filters.setSelectionRequired(true);
        filters.setSpacing(dp(5));
        scroller.addView(filters, new FrameLayout.LayoutParams(-2, -2));
        ColorStateList backgrounds = new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{JianV3.DOWNLOAD_FILL, ToolUi.SURFACE_GROUP});
        ColorStateList foregrounds = new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{JianV3.DOWNLOAD_INK, ToolUi.TEXT_SECONDARY});
        ColorStateList focusRing = new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}},
                new int[]{JianV3.DOWNLOAD_INK, android.graphics.Color.TRANSPARENT});
        for (Filter f : Filter.values()) {
            MaterialButton chip = new MaterialButton(theme, null, com.google.android.material.R.attr.materialButtonTonalStyle);
            chip.setId(View.generateViewId());
            chip.setText(f.label);
            chip.setTag(f);
            chip.setAllCaps(false);
            chip.setMinHeight(dp(48)); chip.setMinimumHeight(dp(48));
            chip.setInsetLeft(0); chip.setInsetRight(0);
            chip.setPaddingRelative(dp(12), chip.getPaddingTop(), dp(12), chip.getPaddingBottom());
            chip.setBackgroundTintList(backgrounds);
            chip.setTextColor(foregrounds);
            chip.setStrokeWidth(dp(1));
            chip.setStrokeColor(focusRing);
            chip.setTypeface(chip.getTypeface(), f == filter ? Typeface.BOLD : Typeface.NORMAL);
            chips.put(f, chip);
            filters.addView(chip, new LinearLayout.LayoutParams(-2, -2));
        }
        filters.check(chips.get(filter).getId());
        filters.addOnButtonCheckedListener((group, id, checked) -> {
            MaterialButton chip = group.findViewById(id);
            if (chip == null) return;
            chip.setTypeface(chip.getTypeface(), checked ? Typeface.BOLD : Typeface.NORMAL);
            if (!checked) return;
            filter = (Filter) chip.getTag();
            selected.clear();
            render();
            scroll.scrollTo(0, 0);
        });
        return scroller;
    }

    private void closeSearch() {
        hideKeyboard();
        search.clearFocus();
        searchOpen = false;
        search.setText("");
        updateChrome();
        searchButton.requestFocus();
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void updateChrome() {
        boolean selecting = !selected.isEmpty();
        show(normalBar, !selecting);
        show(selectionBar, selecting);
        show(pageTitle, !searchOpen);
        show(search, searchOpen);
        show(searchButton, !searchOpen);
        show(closeSearchButton, searchOpen);
        show(sortButton, !searchOpen);
        show(fab, !selecting && !searchOpen);
        if (selecting) {
            setText(selectedCount, "已选 " + selected.size() + " 项");
            String label = selected.size() == visible.size() ? "取消全选" : "全选当前结果";
            if (!TextUtils.equals(selectAll.getContentDescription(), label)) {
                selectAll.setContentDescription(label); selectAll.setTooltipText(label);
            }
        }
    }

    private void refreshAndSchedule() {
        refreshAndSchedule(false);
    }

    private void refreshAndSchedule(boolean periodic) {
        if (applyingBatch || isFinishing() || isDestroyed()) return;
        List<DownloadTask> previous = snapshots;
        String previousError = storageError;
        try {
            Downloads owner = downloads();
            snapshots = periodic ? owner.pollDisplay(previous) : owner.list();
            storageError = owner.storageError();
        } catch (RuntimeException unavailable) {
            storageError = "暂时无法读取任务";
        }
        if (!periodic || previous != snapshots || !TextUtils.equals(previousError, storageError)) render();
        main.removeCallbacks(tick);
        if (resumed) {
            boolean active = false;
            for (DownloadTask task : snapshots) if (task.active()) { active = true; break; }
            main.postDelayed(tick, active ? 1000L : 2500L);
        }
    }

    private void render() {
        if (list == null) return;
        long now = SystemClock.elapsedRealtime();
        String query = searchOpen ? search.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        int[] counts = new int[Filter.values().length];
        HashSet<String> allIds = new HashSet<>(), visibleIds = new HashSet<>();
        List<DownloadTask> result = new ArrayList<>();
        for (DownloadTask task : snapshots) {
            if (task.id == null || !allIds.add(task.id) || !name(task).toLowerCase(Locale.ROOT).contains(query)) continue;
            for (Filter f : Filter.values()) if (f.matches(task)) counts[f.ordinal()]++;
            if (filter.matches(task)) { result.add(task); visibleIds.add(task.id); }
        }
        for (Filter f : Filter.values()) setText(chips.get(f), f.label + " (" + counts[f.ordinal()] + ")");
        selected.retainAll(visibleIds);
        rows.keySet().retainAll(allIds);
        result.sort(switch (sort) {
            case NAME -> Comparator.comparing(DownloaderActivity::name, String.CASE_INSENSITIVE_ORDER);
            case OLDEST -> Comparator.comparingLong(t -> t.created);
            case NEWEST -> Comparator.comparingLong((DownloadTask t) -> t.created).reversed();
        });
        visible = result;
        boolean hadSelection = selectionBar.getVisibility() == View.VISIBLE;
        updateChrome();
        if (hadSelection && selected.isEmpty()) (searchOpen ? search : more).requestFocus();
        boolean showWarning = !TextUtils.isEmpty(storageError);
        if (showWarning) setText(warning, storageError);
        show(warning, showWarning);
        boolean showEmpty = result.isEmpty() && !showWarning;
        show(empty, showEmpty);
        if (showEmpty) setText(emptyLabel, !query.isEmpty() ? "没有匹配的任务"
                : filter == Filter.ALL ? "暂无下载任务" : "暂无" + filter.label + "的任务");
        boolean lostFocus = false, lostA11yFocus = false;
        for (int i = list.getChildCount() - 1; i >= 0; i--) {
            View part = list.getChildAt(i);
            if (!visibleIds.contains(part.getTag())) {
                lostFocus |= part.hasFocus();
                lostA11yFocus |= hasA11yFocus(part);
                list.removeViewAt(i);
            }
        }
        for (int i = 0; i < result.size(); i++) {
            DownloadTask task = result.get(i);
            TaskRow row = rows.get(task.id);
            if (row == null) { row = new TaskRow(task.id); rows.put(task.id, row); }
            row.bind(task, now, i > 0);
            if (list.getChildAt(i) != row.root) {
                boolean focused = row.root.hasFocus();
                if (row.root.getParent() == list) list.removeView(row.root);
                list.addView(row.root, i, new LinearLayout.LayoutParams(-1, -2));
                if (focused) row.heading.requestFocus();
            }
        }
        show(list, !result.isEmpty());
        View fallback = selected.isEmpty() ? chips.get(filter) : selectAll;
        if (lostFocus) fallback.requestFocus();
        if (lostA11yFocus) fallback.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    private static boolean hasA11yFocus(View view) {
        if (view.isAccessibilityFocused()) return true;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            if (hasA11yFocus(group.getChildAt(i))) return true;
        }
        return false;
    }

    private void showSort() {
        showSort(sortButton);
    }

    private void showSort(View anchor) {
        PopupMenu popup = new PopupMenu(theme, anchor);
        for (Sort option : Sort.values()) {
            popup.getMenu().add(1, option.ordinal(), option.ordinal(), option.label).setChecked(option == sort);
        }
        popup.getMenu().setGroupCheckable(1, true, true);
        popup.setOnMenuItemClickListener(item -> {
            sort = Sort.values()[item.getItemId()];
            render(); scroll.scrollTo(0, 0);
            return true;
        });
        popup.show();
    }

    private void showMore() {
        PopupMenu popup = new PopupMenu(theme, more);
        if (searchOpen) popup.getMenu().add("排序任务").setOnMenuItemClickListener(item -> { showSort(more); return true; });
        popup.getMenu().add("设置").setOnMenuItemClickListener(item -> { Downloads.openSettings(this); return true; });
        if (!visible.isEmpty()) popup.getMenu().add("选择当前任务").setOnMenuItemClickListener(item -> { toggleAll(); return true; });
        popup.getMenu().add("使用帮助").setOnMenuItemClickListener(item -> { HelpActivity.open(this); return true; });
        popup.show();
    }

    private void toggleAll() {
        if (visible.isEmpty()) return;
        if (selected.size() == visible.size()) selected.clear();
        else for (DownloadTask item : visible) selected.add(item.id);
        render();
        if (!selected.isEmpty()) selectAll.requestFocus();
    }

    private void toggleSelection(String id) {
        boolean entering = selected.isEmpty();
        if (!selected.remove(id)) selected.add(id);
        if (entering && searchOpen) hideKeyboard();
        render();
        if (entering) selectAll.requestFocus();
    }

    private void showCreate() {
        if (applyingBatch || sheet != null) return;
        sheet = new DownloadCreateSheet(this, theme, () -> {
            requestNotificationPermission();
            selected.clear();
            if (searchOpen) closeSearch();
            filters.check(chips.get(Filter.ALL).getId());
            refreshAndSchedule();
            scroll.scrollTo(0, 0);
            toast("已加入下载队列");
        }, () -> sheet = null);
        sheet.show();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || permissionRequested
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        permissionRequested = true;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
    }

    private final class TaskRow {
        final String id;
        final LinearLayout root = new LinearLayout(DownloaderActivity.this);
        final LinearLayout heading = new LinearLayout(DownloaderActivity.this);
        final ImageView fileIcon;
        final TextView title, summary, speed;
        final LinearProgressIndicator progress = DownloadUi.progress(theme, 1000, "下载进度");
        final MaterialButton quick, menu;
        final View hairline;
        DownloadTask snapshot;
        Command quickAction;
        String iconKey;
        long sampleTime, sampleBytes, bytesPerSecond;
        boolean converted;

        TaskRow(String id) {
            this.id = id;
            root.setTag(id);
            root.setMinimumHeight(dp(72));
            root.setOrientation(LinearLayout.VERTICAL);
            hairline = new View(DownloaderActivity.this);
            hairline.setBackgroundColor(ToolUi.OUTLINE_SUBTLE);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(-1, dp(1));
            lineParams.setMarginStart(dp(12)); lineParams.setMarginEnd(dp(12));
            root.addView(hairline, lineParams);

            // The title remains directly under the row's clickable heading.
            LinearLayout content = new LinearLayout(DownloaderActivity.this);
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.setPaddingRelative(dp(10), dp(7), dp(2), dp(7));
            root.addView(content, new LinearLayout.LayoutParams(-1, -2));
            fileIcon = AppIcons.image(DownloaderActivity.this, "file", JianV3.DOWNLOAD_INK, 24);
            fileIcon.setPadding(dp(8), dp(8), dp(8), dp(8));
            content.addView(fileIcon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            heading.setOrientation(LinearLayout.VERTICAL);
            heading.setPaddingRelative(dp(9), dp(3), 0, dp(3));
            heading.setMinimumHeight(dp(48));
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setFocusable(true);
            heading.setBackground(selectableBackground());
            View.OnLongClickListener hold = view -> { toggleSelection(id); return true; };
            heading.setOnLongClickListener(hold);
            content.setOnLongClickListener(hold);
            content.setOnClickListener(v -> rowClick());
            content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            content.setFocusable(false);
            heading.setOnClickListener(v -> rowClick());
            content.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            title = ToolUi.text(DownloaderActivity.this, "", 15);
            title.setTypeface(null, Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            ToolUi.add(DownloaderActivity.this, heading, title, 0);
            ToolUi.add(DownloaderActivity.this, heading, progress, 4);
            summary = ToolUi.subtitle(DownloaderActivity.this, "");
            ToolUi.add(DownloaderActivity.this, heading, summary, 2);
            speed = ToolUi.subtitle(DownloaderActivity.this, "");
            speed.setTextColor(JianV3.DOWNLOAD_INK);
            ToolUi.add(DownloaderActivity.this, heading, speed, 0);

            quick = DownloadUi.action(theme, "", null, false,
                    () -> { if (quickAction != null) execute(quickAction, Collections.singletonList(id)); });
            quick.setTextSize(12);
            quick.setMinWidth(dp(48)); quick.setMinimumWidth(dp(48));
            quick.setMinHeight(dp(48)); quick.setMinimumHeight(dp(48));
            quick.setInsetLeft(0); quick.setInsetRight(0);
            quick.setPaddingRelative(dp(6), 0, dp(6), 0);
            content.addView(quick, new LinearLayout.LayoutParams(-2, -2));
            menu = icon("more", "更多任务操作", () -> showTaskMenu(id, menuAnchor()));
            content.addView(menu, target());
        }

        private View menuAnchor() { return menu; }

        private void rowClick() {
            if (!selected.isEmpty()) toggleSelection(id);
            else if (snapshot != null) execute(snapshot.state == DownloadTask.State.COMPLETED && (!snapshot.hls || converted)
                    ? Command.OPEN : Command.DETAILS, Collections.singletonList(id));
        }

        void bind(DownloadTask task, long now, boolean line) {
            snapshot = task;
            converted = task.hls && task.state == DownloadTask.State.COMPLETED && task.converted;
            show(hairline, line);
            String taskName = name(task);
            setText(title, taskName);
            String menuLabel = "更多操作：" + taskName;
            if (!TextUtils.equals(menu.getContentDescription(), menuLabel)) menu.setContentDescription(menuLabel);
            boolean selection = selected.contains(id);
            if (heading.isSelected() != selection) {
                heading.setSelected(selection);
                root.setBackgroundColor(selection ? JianV3.DOWNLOAD_FILL : android.graphics.Color.TRANSPARENT);
            }
            String nextIcon = selection ? "check" : fileIcon(task);
            if (!TextUtils.equals(iconKey, nextIcon)) {
                iconKey = nextIcon;
                fileIcon.setImageDrawable(AppIcons.drawable(DownloaderActivity.this, iconKey, JianV3.DOWNLOAD_INK));
                fileIcon.setBackground(selection ? null
                        : ToolUi.shape(DownloaderActivity.this, JianV3.DOWNLOAD_FILL, 12, 0));
            }
            boolean known = task.total > 0;
            boolean fetching = task.state == DownloadTask.State.RUNNING;
            boolean progressVisible = fetching || known && task.state == DownloadTask.State.PAUSED;
            if (progress.isIndeterminate() != (fetching && !known)) progress.setIndeterminate(fetching && !known);
            show(progress, progressVisible);
            int permille = known ? progress(task) : 0;
            if (known && progressVisible && progress.getProgress() != permille) progress.setProgressCompat(permille, false);
            setText(summary, rowSummary(task, known, permille, converted));
            int summaryColor = task.state == DownloadTask.State.FAILED ? ToolUi.ERROR
                    : task.state == DownloadTask.State.COMPLETED && (!task.hls || converted) ? ToolUi.SUCCESS
                    : task.state == DownloadTask.State.QUEUED || task.state == DownloadTask.State.PAUSED
                        || (task.state == DownloadTask.State.COMPLETED && !converted) ? ToolUi.WARNING : ToolUi.TEXT_SECONDARY;
            if (summary.getCurrentTextColor() != summaryColor) summary.setTextColor(summaryColor);
            sample(task, now, fetching);
            show(speed, fetching && bytesPerSecond > 0);
            if (fetching && bytesPerSecond > 0) {
                String eta = known && task.done < task.total ? estimate(task.total - task.done, bytesPerSecond) : "";
                setText(speed, bytes(bytesPerSecond) + "/s" + eta);
            }
            Command next = quickCommand(task);
            if (next != quickAction) {
                quickAction = next;
                if (next != null) {
                    setText(quick, next.label);
                    if (next == Command.PAUSE) { // Compact active affordance; keep its accessible name.
                        quick.setText(""); quick.setIconResource(AppIcons.resource("pause"));
                        quick.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
                        quick.setIconPadding(0); quick.setIconSize(dp(20));
                    } else {
                        quick.setIcon(null); quick.setContentDescription(null);
                    }
                    quick.setTooltipText(next.label);
                }
            }
            if (next != null) {
                String actionLabel = next.label + "：" + taskName;
                if (!TextUtils.equals(quick.getContentDescription(), actionLabel)) quick.setContentDescription(actionLabel);
            }
            show(quick, selected.isEmpty() && next != null);
            show(menu, selected.isEmpty());
        }

        private void sample(DownloadTask task, long now, boolean running) {
            if (!running || sampleTime == 0 || task.done < sampleBytes || now - sampleTime > 5000) {
                sampleTime = running ? now : 0; sampleBytes = task.done; bytesPerSecond = 0;
            } else if (now - sampleTime >= 900) {
                bytesPerSecond = (long) ((task.done - sampleBytes) * 1000.0 / (now - sampleTime));
                sampleTime = now; sampleBytes = task.done;
            }
        }
    }

    private static Command quickCommand(DownloadTask task) {
        if (task.active()) return Command.PAUSE;
        if (task.state == DownloadTask.State.PAUSED) return Command.RESUME;
        return task.state == DownloadTask.State.FAILED && task.retryable ? Command.RETRY : null;
    }

    private void showTaskMenu(String id, View anchor) {
        if (applyingBatch) return;
        DownloadTask task = downloads().get(id);
        if (task == null) return;
        List<String> ids = Collections.singletonList(id);
        PopupMenu popup = new PopupMenu(theme, anchor);
        if (task.state == DownloadTask.State.COMPLETED) {
            if (task.hls && !downloads().hasConverted(id)) add(popup, Command.CONVERT, ids);
            else {
                add(popup, Command.OPEN, ids);
                if (!task.inSelectedFolder) add(popup, Command.EXPORT, ids);
            }
        }
        add(popup, Command.DETAILS, ids);
        for (Command cmd : TASK_MUTATIONS) {
            if (cmd != quickCommand(task) && cmd.applies(task)) add(popup, cmd, ids);
        }
        popup.show();
    }

    private void showBatch() {
        if (selected.isEmpty() || applyingBatch) return;
        PopupMenu popup = new PopupMenu(theme, batch);
        for (Command cmd : TASK_MUTATIONS) {
            List<String> eligible = new ArrayList<>();
            for (DownloadTask task : visible) if (selected.contains(task.id) && cmd.applies(task)) eligible.add(task.id);
            if (!eligible.isEmpty()) add(popup, cmd, eligible, cmd.label + " (" + eligible.size() + ")");
        }
        if (popup.getMenu().size() > 0) popup.show();
    }

    private void add(PopupMenu menu, Command cmd, List<String> ids) { add(menu, cmd, ids, cmd.label); }
    private void add(PopupMenu menu, Command cmd, List<String> ids, String label) {
        menu.getMenu().add(label).setOnMenuItemClickListener(item -> { execute(cmd, ids); return true; });
    }

    private void execute(Command cmd, List<String> ids) {
        if (applyingBatch) return;
        switch (cmd) {
            case DETAILS -> showDetails(ids.get(0));
            case OPEN, EXPORT, CONVERT -> {
                String id = ids.get(0);
                try {
                    if (cmd == Command.OPEN) downloads().openResult(this, id);
                    else if (cmd == Command.EXPORT) downloads().exportResult(this, id);
                    else downloads().convertHls(this, id);
                } catch (RuntimeException unavailable) { toast("暂时无法执行此操作"); }
            }
            case CANCEL, REMOVE -> {
                androidx.appcompat.app.AlertDialog confirm = DownloadUi.dialog(theme).setTitle(cmd.label)
                    .setMessage(cmd == Command.CANCEL ? "将停止这 " + ids.size() + " 项任务并清理未完成的临时文件。"
                            : "将删除这 " + ids.size() + " 项的下载记录和应用内文件，已另存的文件会保留。")
                    .setNegativeButton("保留", null).setPositiveButton(cmd.label, (dialog, which) -> mutate(cmd, ids)).show();
                DownloadUi.danger(confirm, android.content.DialogInterface.BUTTON_POSITIVE);
            }
            default -> mutate(cmd, ids);
        }
    }

    private void mutate(Command cmd, List<String> ids) {
        if (applyingBatch) return;
        if (ids.size() == 1) {
            finishMutation(applyMutation(cmd, ids), false);
            return;
        }
        applyingBatch = true;
        main.removeCallbacks(tick);
        batch.setEnabled(false);
        // The facade retains responsibility for per-task state checks, serial persistence and cleanup.
        new Thread(() -> {
            boolean skipped = true;
            try { skipped = applyMutation(cmd, ids); }
            finally {
                boolean result = skipped;
                main.post(() -> finishMutation(result, true));
            }
        }, "jian-download-batch").start();
    }

    private boolean applyMutation(Command cmd, List<String> ids) {
        boolean skipped = false;
        Downloads owner = downloads();
        for (String id : ids) {
            DownloadTask current = owner.get(id);
            if (current == null || !cmd.applies(current)) { skipped = true; continue; }
            try {
                switch (cmd) {
                    case PAUSE -> owner.pause(id);
                    case RESUME -> owner.resume(id);
                    case RETRY -> owner.retry(id);
                    case CANCEL -> owner.cancel(id);
                    case REMOVE -> owner.remove(id);
                    default -> { }
                }
            } catch (RuntimeException unavailable) { skipped = true; }
        }
        return skipped;
    }

    private void finishMutation(boolean skipped, boolean batchCompleted) {
        applyingBatch = false;
        if (isFinishing() || isDestroyed()) return;
        if (batchCompleted) batch.setEnabled(true);
        selected.clear();
        refreshAndSchedule();
        if (skipped && resumed) toast("有任务状态已变化或暂时无法操作");
    }

    private void showDetails(String id) {
        DownloadTask task = downloads().get(id);
        if (task == null) return;
        boolean converted = task.hls && downloads().hasConverted(id);
        StringBuilder message = new StringBuilder("状态：").append(state(task, converted));
        if (task.total >= 0) message.append(task.hls ? "\n下载片段大小：" : "\n大小：").append(bytes(task.total));
        if (!TextUtils.isEmpty(task.mime)) message.append("\n类型：").append(task.mime);
        if (task.state != DownloadTask.State.COMPLETED && task.state != DownloadTask.State.CANCELLED)
            message.append("\n续传：").append(task.hls ? "尝试复用仍有效的已下载片段" : "取决于服务器和文件是否仍支持安全续传");
        if (!TextUtils.isEmpty(task.error)) message.append("\n").append(task.error);
        var details = DownloadUi.dialog(theme).setTitle(name(task)).setMessage(message)
                .setNegativeButton("关闭", null);
        Command action = task.state == DownloadTask.State.COMPLETED && task.hls && !converted ? Command.CONVERT : null;
        if (action != null) details.setPositiveButton(action.label, (d, w) -> execute(action, Collections.singletonList(id)));
        details.show();
    }

    private static String rowSummary(DownloadTask t, boolean known, int permille, boolean converted) {
        String status = state(t, converted);
        if (t.state == DownloadTask.State.FAILED) return TextUtils.isEmpty(t.error) ? status : status + " · " + t.error;
        if (t.state == DownloadTask.State.COMPLETED) return t.total >= 0 && !converted ? bytes(t.total) + " · " + status : status;
        if (known && (t.state == DownloadTask.State.RUNNING || t.state == DownloadTask.State.PAUSED))
            return bytes(t.done) + " / " + bytes(t.total) + " · " + (permille / 10) + "% · " + status;
        return t.done > 0 && t.state == DownloadTask.State.RUNNING ? bytes(t.done) + " · " + status : status;
    }

    private static String state(DownloadTask t, boolean converted) {
        if (t.state == null) return "状态未知";
        return switch (t.state) {
            case QUEUED -> "排队中";
            case RUNNING -> "下载中";
            case PAUSED -> "已暂停";
            case COMPLETED -> t.hls && !converted ? "待转 MP4" : "已完成";
            case FAILED -> "错误";
            case CANCELLED -> "已取消";
        };
    }

    private static int progress(DownloadTask t) {
        return t.done >= t.total ? 1000 : Math.min(999, (int) (Math.max(0, t.done) * 1000.0 / t.total));
    }

    private static String estimate(long remaining, long bytesPerSecond) {
        double seconds = Math.ceil((double) remaining / bytesPerSecond);
        if (seconds > 86400) return "";
        return seconds < 60 ? " · 约剩 " + (long) seconds + " 秒"
                : " · 约剩 " + (long) Math.ceil(seconds / 60) + " 分钟";
    }

    private static String bytes(long count) {
        if (count < 1024) return Math.max(0, count) + " B";
        double value = count / 1024.0;
        for (String unit : new String[]{"KiB", "MiB", "GiB", "TiB"}) {
            if (value < 1024 || unit.equals("TiB")) return String.format(Locale.CHINA, "%.1f %s", value, unit);
            value /= 1024;
        }
        return "";
    }

    private static String name(DownloadTask t) { return TextUtils.isEmpty(t.name) ? "等待识别文件名" : t.name; }

    private static String fileIcon(DownloadTask t) {
        String mime = t.mime == null ? "" : t.mime.toLowerCase(Locale.ROOT);
        String suffix = name(t).toLowerCase(Locale.ROOT);
        if (t.hls || mime.startsWith("video/") || suffix.endsWith(".mp4")) return "video";
        if (mime.startsWith("image/") || suffix.matches(".*\\.(jpg|jpeg|png|webp|gif)$")) return "image";
        if (mime.startsWith("audio/")) return "play";
        if (mime.equals("application/pdf") || suffix.endsWith(".pdf")) return "pdf";
        if (suffix.matches(".*\\.(apk|zip|7z|rar|gz)$")) return "package";
        if (suffix.matches(".*\\.(docx?|md|txt|xlsx?|pptx?)$")) return "edit";
        return "file";
    }

    private android.graphics.drawable.Drawable selectableBackground() {
        android.util.TypedValue value = new android.util.TypedValue();
        theme.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        return value.resourceId == 0 ? null : theme.getDrawable(value.resourceId);
    }

    private LinearLayout toolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(4), dp(3), dp(4), dp(3));
        bar.setMinimumHeight(dp(56));
        return bar;
    }

    private TextView heading(String label) {
        TextView text = ToolUi.text(this, label, 20);
        text.setTypeface(null, Typeface.BOLD);
        text.setSingleLine(true); text.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) text.setAccessibilityHeading(true);
        return text;
    }

    private MaterialButton icon(String key, String label, Runnable action) {
        return MaterialUi.iconAction(theme, AppIcons.resource(key), label, action);
    }

    private LinearLayout.LayoutParams target() { return new LinearLayout.LayoutParams(dp(48), dp(48)); }
    private Downloads downloads() { return Downloads.get(this); }
    private int dp(int n) { return ToolUi.dp(this, n); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
    private static void setText(TextView view, String text) { if (!TextUtils.equals(view.getText(), text)) view.setText(text); }
    private static void show(View view, boolean shown) {
        int flag = shown ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != flag) view.setVisibility(flag);
    }
}
