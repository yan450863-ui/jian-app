package cn.jianapp;

import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
import static android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
import static android.provider.DocumentsContract.Document.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Parcelable;
import android.os.Environment;
import android.os.StatFs;
import android.text.Editable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import cn.jianapp.archive.ArchiveEntry;
import cn.jianui.JianUi;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONArray;

import java.text.Collator;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Upper/lower directory panes for phone storage and explicitly granted SAF trees. */
public final class FileManagerActivity extends Activity {
    private static final int PICK_ONE = 701, PICK_TWO = 702, PICK_TARGET = 703;
    private static final String OPEN_PHONE = "openPhone";
    private static final int ADJUST_UP = 0x00010001, ADJUST_DOWN = 0x00010002,
            EXPAND_LOWER = 0x00010003, COLLAPSE_LOWER = 0x00010004;
    private static final int MAX_DEPTH = 64;
    private static final AtomicBoolean MUTATION_RUNNING = new AtomicBoolean();
    private final ExecutorService readers = Executors.newFixedThreadPool(2);
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final DateFormat dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    private FileManagerStore store;
    private Context dialogContext;
    private SharedPreferences prefs;
    private Pane[] panes;
    private LinearLayout body;
    private View divider, searchButton, moreButton;
    private View historyBack, historyForward, newButton, parentButton;
    private TextView locationTitle, storageSummary;
    private int active;
    private boolean resumedOnce;
    private float lowerShare, expandedLowerShare = FileManagerStackLayout.DEFAULT_EXPANDED_SHARE;
    private boolean lowerContentVisible;
    private PendingTransfer pendingPicker;
    private FileManagerStore.Control operation;

    public static void open(Context context) {
        Intent intent = new Intent(context, FileManagerActivity.class);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    static void openFolders(Activity activity) {
        activity.startActivity(new Intent(activity, FileManagerActivity.class));
    }

    static void openPhone(Activity activity) {
        activity.startActivity(new Intent(activity, FileManagerActivity.class).putExtra(OPEN_PHONE, true));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new FileManagerStore(this);
        dialogContext = new android.view.ContextThemeWrapper(this, cn.jianapp.common.R.style.Theme_JianHostMaterial);
        prefs = getSharedPreferences("file_manager_v3", MODE_PRIVATE);
        int layoutVersion = prefs.getInt("stacked_layout_version", 0);
        lowerShare = FileManagerStackLayout.restoreShare(layoutVersion, prefs.getFloat("stacked_lower_share", 0));
        float expanded = FileManagerStackLayout.restoreShare(layoutVersion, prefs.getFloat("stacked_expanded_share", 0));
        if (expanded > 0) expandedLowerShare = expanded;
        // Fresh entries show both phone-storage panes; recreation retains the workspace.
        if (state == null) lowerShare = expandedLowerShare = 0.5f;
        active = lowerShare > 0 && prefs.getInt("active", 1) == 0 ? 0 : 1;
        build();
        boolean startOnPhone = state == null || getIntent().getBooleanExtra(OPEN_PHONE, false);
        getIntent().removeExtra(OPEN_PHONE);
        for (Pane pane : panes) {
            restore(pane);
            if (PhoneDirectories.local(pane.location)) pane.location = PhoneDirectories.inPhone(pane.location);
            if (startOnPhone || pane.location == null) {
                pane.location = PhoneDirectories.phone();
                pane.query = "";
            }
            if (pane.location != null) load(pane, pane.location, true, false);
            else showPane(pane);
        }
        renderMode();
        persist(false);
    }

    private void build() {
        ToolUi.window(this);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(JianV3.BACKGROUND);
        getWindow().setNavigationBarColor(JianV3.BACKGROUND);
        LinearLayout root = column(JianV3.BACKGROUND);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom));
            }
            return insets;
        });
        LinearLayout top = row();
        top.addView(icon("back", "返回", this::onBackPressed), square());
        locationTitle = heading("/storage/emulated/0/", 17);
        locationTitle.setSingleLine(true); locationTitle.setEllipsize(TextUtils.TruncateAt.START);
        locationTitle.setMinimumHeight(dp(48)); locationTitle.setGravity(Gravity.CENTER_VERTICAL);
        locationTitle.setOnClickListener(v -> pathClick(panes[active]));
        top.addView(locationTitle, new LinearLayout.LayoutParams(0, -2, 1));
        searchButton = icon("search", "搜索当前目录", this::search);
        moreButton = icon("more", "目录菜单", () -> directoryMenu(moreButton, panes[active]));
        top.addView(searchButton, square()); top.addView(moreButton, square());
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));
        storageSummary = label("", 12, JianV3.MUTED);
        storageSummary.setPadding(dp(12), 0, dp(12), dp(4));
        root.addView(storageSummary, new LinearLayout.LayoutParams(-1, -2));

        body = column(Color.TRANSPARENT); body.setPadding(dp(6), 0, dp(6), dp(4));
        panes = new Pane[]{new Pane(0), new Pane(1)};
        body.addView(panes[1].surface, new LinearLayout.LayoutParams(-1, 0, 1));
        divider = divider(); body.addView(divider, new LinearLayout.LayoutParams(-1, dp(48)));
        body.addView(panes[0].surface, new LinearLayout.LayoutParams(-1, dp(48)));
        body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (b - t != ob - ot) applyStack(); });
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout navigation = row();
        historyBack = icon("back", "后退", () -> history(panes[active], -1));
        historyForward = icon("back", "前进", () -> history(panes[active], 1));
        historyForward.setRotation(180);
        newButton = icon("add", "新建文件或文件夹", this::createMenu);
        View switchPane = icon("rotate", "切换上下窗口", () -> {
            if (active == 1 && !lowerContentVisible) expandLower(); else chooseActive(1 - active);
        });
        parentButton = icon("back", "上一级", () -> up(panes[active]));
        parentButton.setRotation(90);
        for (View action : new View[]{historyBack, historyForward, newButton, switchPane, parentButton})
            navigation.addView(action, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(navigation, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private final class Pane {
        final int index;
        final LinearLayout surface, directory;
        final ImageView parent;
        final TextView path, count, emptyText;
        final View all, batch, systemFolder;
        final FrameLayout content;
        final LinearLayout empty;
        final ListView list;
        final Rows rows;
        final FileManagerSelection selection = new FileManagerSelection();
        final LinkedHashMap<Uri, Scroll> scrolls = new LinkedHashMap<>();
        final List<FileManagerStore.Location> back = new ArrayList<>(), forward = new ArrayList<>();
        FileManagerStore.Location location, pendingLocation, visited;
        FileManagerStore.Listing listing;
        CancellationSignal signal;
        String query = "", error;
        int sort;
        boolean loading;
        Parcelable collapsedScroll;
        int rowsRevision, collapsedRevision;

        Pane(int index) {
            this.index = index;
            surface = column(Color.TRANSPARENT);
            surface.setBackground(ToolUi.shape(FileManagerActivity.this, JianV3.SURFACE, 16, JianV3.DIVIDER));
            surface.setClipToOutline(true);
            directory = row();
            parent = (ImageView) icon("back", (index == 1 ? "上层" : "下层") + "上一级", () -> {
                chooseActive(index);
                if (!selection.isEmpty()) clearSelection(this); else up(this);
            });
            directory.addView(parent, square());
            path = textAction("", () -> pathClick(this));
            path.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); path.setPadding(dp(5), 0, dp(2), 0);
            path.setSingleLine(true); path.setEllipsize(TextUtils.TruncateAt.START);
            directory.addView(path, new LinearLayout.LayoutParams(0, dp(48), 1));
            count = label("", 12, JianV3.MUTED);
            count.setSingleLine(true);
            count.setPadding(dp(4), 0, dp(12), 0); directory.addView(count);
            all = textAction("全选", () -> { chooseActive(index); selectAll(this); });
            all.setMinimumWidth(dp(48)); all.setContentDescription((index == 1 ? "上层" : "下层") + "全选");
            directory.addView(all, new LinearLayout.LayoutParams(-2, dp(48)));
            batch = icon("more", (index == 1 ? "上层" : "下层") + "批量操作", () -> {});
            batch.setOnClickListener(v -> {
                chooseActive(index);
                if (!loading && listing != null && !selection.isEmpty())
                    itemMenu(v, listing, selection.snapshot(), true, index);
            });
            directory.addView(batch, square());
            all.setVisibility(View.GONE); batch.setVisibility(View.GONE);
            surface.addView(directory, new LinearLayout.LayoutParams(-1, -2));

            content = new FrameLayout(FileManagerActivity.this);
            list = new ListView(FileManagerActivity.this);
            list.setDivider(new ColorDrawable(JianV3.DIVIDER)); list.setDividerHeight(dp(1));
            list.setCacheColorHint(Color.TRANSPARENT); list.setSelector(ripple(Color.TRANSPARENT, 0));
            rows = new Rows(this); list.setAdapter(rows);
            list.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) chooseActive(index);
                return false;
            });
            list.setOnItemClickListener((p, v, position, id) -> {
                if (v instanceof ItemRow && ((ItemRow) v).boundListing == listing) rowClick(this, ((ItemRow) v).entry);
            });
            list.setOnItemLongClickListener((p, v, position, id) -> {
                if (v instanceof ItemRow && ((ItemRow) v).boundListing == listing) {
                    chooseActive(index); toggleSelection(this, ((ItemRow) v).entry);
                }
                return true;
            });
            content.addView(list, new FrameLayout.LayoutParams(-1, -1));
            empty = column(Color.TRANSPARENT); empty.setGravity(Gravity.CENTER); empty.setPadding(dp(16), 0, dp(16), 0);
            emptyText = label("", 14, JianV3.MUTED); emptyText.setGravity(Gravity.CENTER); empty.addView(emptyText);
            systemFolder = ToolUi.button(FileManagerActivity.this,"在系统文件夹打开", () -> {
                if (PhoneDirectories.local(location) && !IncomingSourceAccess.allFiles()) {
                    chooseActive(index);
                    StorageLevels.openPhone(FileManagerActivity.this);
                    return;
                }
                if (location != null) PhoneDirectories.openSystem(FileManagerActivity.this, PhoneDirectories.local(location)
                        ? PhoneDirectories.hint(new java.io.File(location.id())) : location.uri());
            });
            empty.addView(systemFolder, new LinearLayout.LayoutParams(-2, -2)); systemFolder.setVisibility(View.GONE);
            emptyText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            content.addView(empty, new FrameLayout.LayoutParams(-1, -1));
            surface.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
            if (index == 0) { content.setVisibility(View.GONE); installLowerActions(path); }
        }
    }

    private static final class Scroll {
        final String id;
        final int index, offset;
        Scroll(String id, int index, int offset) { this.id = id; this.index = index; this.offset = offset; }
    }

    private void rememberScroll(Pane pane) {
        if (!pane.list.isShown() || pane.listing == null || !pane.query.isEmpty() || pane.list.getChildCount() == 0) return;
        int index = pane.list.getFirstVisiblePosition();
        View first = pane.list.getChildAt(0);
        if (index >= 0 && first instanceof ItemRow && ((ItemRow) first).boundListing == pane.listing) {
            pane.scrolls.put(pane.listing.location.uri(), new Scroll(((ItemRow) first).entry.id, index, first.getTop()));
            if (pane.scrolls.size() > 64) pane.scrolls.remove(pane.scrolls.keySet().iterator().next());
        }
    }

    private void restoreScroll(Pane pane) {
        if (pane.listing == null || pane.rows.data.isEmpty()) return;
        Scroll scroll = pane.scrolls.get(pane.listing.location.uri());
        if (scroll == null) { pane.list.setSelection(0); return; }
        int position = Math.min(scroll.index, pane.rows.data.size() - 1);
        for (int i = 0; i < pane.rows.data.size(); i++) if (pane.rows.data.get(i).id.equals(scroll.id)) { position = i; break; }
        pane.list.setSelectionFromTop(position, scroll.offset);
    }

    private void restore(Pane pane) {
        pane.sort = Math.max(0, Math.min(3, prefs.getInt("sort" + pane.index, 0)));
        try {
            Uri tree = Uri.parse(prefs.getString("tree" + pane.index, ""));
            if (!FileManagerStore.treeUri(tree)) return;
            JSONArray path = new JSONArray(prefs.getString("path" + pane.index, "[]"));
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < Math.min(MAX_DEPTH, path.length()); i++) ids.add(path.getString(i));
            pane.location = ids.isEmpty() ? store.root(tree) : new FileManagerStore.Location(tree, ids);
            pane.scrolls.put(pane.location.uri(), new Scroll(prefs.getString("item" + pane.index, ""),
                    Math.max(0, prefs.getInt("scroll" + pane.index, 0)), prefs.getInt("offset" + pane.index, 0)));
        } catch (Exception invalid) { pane.location = null; }
    }

    private void persist(boolean captureScroll) {
        SharedPreferences.Editor edit = prefs.edit().putInt("active", active)
                .putInt("stacked_layout_version", FileManagerStackLayout.VERSION)
                .putFloat("stacked_lower_share", lowerShare).putFloat("stacked_expanded_share", expandedLowerShare);
        for (Pane pane : panes) {
            if (captureScroll) rememberScroll(pane);
            edit.putInt("sort" + pane.index, pane.sort);
            if (pane.location != null) {
                edit.putString("tree" + pane.index, pane.location.tree.toString()).putString("path" + pane.index,
                        new JSONArray(pane.location.ids).toString());
                Scroll scroll = pane.scrolls.get(pane.location.uri());
                edit.putString("item" + pane.index, scroll == null ? "" : scroll.id)
                        .putInt("scroll" + pane.index, scroll == null ? 0 : scroll.index)
                        .putInt("offset" + pane.index, scroll == null ? 0 : scroll.offset);
            }
        }
        edit.apply();
    }

    private void load(Pane pane, FileManagerStore.Location candidate, boolean fallback, boolean resetQuery) {
        load(pane, candidate, fallback, resetQuery, 0);
    }

    private void load(Pane pane, FileManagerStore.Location candidate, boolean fallback, boolean resetQuery, int direction) {
        rememberScroll(pane);
        if (pane.signal != null) pane.signal.cancel();
        CancellationSignal signal = new CancellationSignal(); pane.signal = signal;
        pane.pendingLocation = candidate;
        pane.loading = true; pane.error = null;
        if (resetQuery) pane.query = "";
        showPane(pane);
        renderPathBar(pane);
        readers.execute(() -> {
            FileManagerStore.Listing result = null;
            String failure = null;
            try { result = PhoneDirectories.local(candidate) ? PhoneDirectories.list(candidate, signal, fallback) : store.load(candidate, fallback, signal); }
            catch (Exception e) { failure = e instanceof java.io.IOException ? e.getMessage() : "无法访问目录，请检查授权。"; }
            FileManagerStore.Listing loaded = result; String message = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || signal != pane.signal || signal.isCanceled()) return;
                pane.loading = false; pane.signal = null; pane.pendingLocation = null;
                if (loaded == null) {
                    pane.error = message == null ? "无法读取此目录。" : message;
                    pane.location = candidate; pane.listing = null; pane.selection.clear();
                } else {
                    FileManagerStore.Location previous = pane.visited;
                    boolean changed = previous != null && !previous.sameScope(loaded.location);
                    if (direction < 0) {
                        if (!pane.back.isEmpty()) pane.back.remove(pane.back.size() - 1);
                        if (changed) push(pane.forward, previous);
                    } else if (direction > 0) {
                        if (!pane.forward.isEmpty()) pane.forward.remove(pane.forward.size() - 1);
                        if (changed) push(pane.back, previous);
                    } else if (changed && (!fallback || resetQuery)) {
                        push(pane.back, previous);
                        pane.forward.clear();
                    }
                    pane.visited = loaded.location;
                    boolean same = pane.listing != null && pane.listing.location.sameScope(loaded.location);
                    pane.selection.reconcile(same, loaded.entries);
                    pane.location = loaded.location; pane.listing = loaded;
                }
                showPane(pane);
                renderPathBar(pane);
                if (loaded == null && !fallback && pane.index == active && pane.list.getVisibility() == View.VISIBLE)
                    message("无法进入目录", pane.error, JianUi.ERROR);
                persist(false);
            });
        });
    }

    private void showPane(Pane pane) {
        List<FileManagerStore.Entry> entries = new ArrayList<>();
        if (pane.listing != null) {
            String q = pane.query.toLowerCase(Locale.ROOT);
            for (FileManagerStore.Entry entry : pane.listing.entries)
                if (entry.name.toLowerCase(Locale.ROOT).contains(q)) entries.add(entry);
            Collator names = Collator.getInstance(Locale.CHINA);
            Comparator<FileManagerStore.Entry> name = (a, b) -> names.compare(a.name, b.name);
            Comparator<FileManagerStore.Entry> order = pane.sort == 1 ? name.reversed()
                    : pane.sort == 2 ? Comparator.comparingLong((FileManagerStore.Entry e) -> e.modified).reversed().thenComparing(name)
                    : pane.sort == 3 ? Comparator.comparingLong((FileManagerStore.Entry e) -> e.bytes).reversed().thenComparing(name) : name;
            entries.sort(Comparator.comparing((FileManagerStore.Entry e) -> !e.directory()).thenComparing(order).thenComparing(e -> e.id));
        }
        pane.rows.data = entries; pane.rowsRevision++; pane.rows.notifyDataSetChanged();
        renderPathBar(pane);
        boolean empty = pane.loading || pane.listing == null || entries.isEmpty();
        pane.empty.setVisibility(empty ? View.VISIBLE : View.GONE);
        pane.systemFolder.setVisibility(!pane.loading && pane.error != null && pane.location != null ? View.VISIBLE : View.GONE);
        ((TextView) pane.systemFolder).setText(PhoneDirectories.local(pane.location) && !IncomingSourceAccess.allFiles()
                ? "授权访问手机存储" : "在系统文件夹打开");
        pane.list.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);
        pane.emptyText.setText(pane.loading ? "正在读取…" : pane.error != null ? pane.error
                : pane.listing == null ? "未选择文件夹" : pane.query.isEmpty() ? "此文件夹为空" : "没有匹配项");
        pane.emptyText.setTextColor(pane.loading ? JianUi.WARNING : pane.error != null ? JianUi.ERROR : JianV3.MUTED);
        if (!empty && (pane.index != 0 || lowerContentVisible)) restoreScroll(pane);
    }

    private void chooseActive(int index) {
        if (active != index) {
            active = index; renderMode(); persist(false);
        }
    }

    private void renderMode() {
        for (Pane pane : panes) renderPathBar(pane);
        applyStack();
    }

    private static void push(List<FileManagerStore.Location> history, FileManagerStore.Location location) {
        history.add(location);
        if (history.size() > 64) history.remove(0);
    }

    private void history(Pane pane, int direction) {
        List<FileManagerStore.Location> history = direction < 0 ? pane.back : pane.forward;
        if (operation != null || pane.loading || history.isEmpty()) return;
        load(pane, history.get(history.size() - 1), false, true, direction);
    }

    private void renderNavigation() {
        if (historyBack == null || panes == null) return;
        Pane pane = panes[active];
        boolean idle = !pane.loading && operation == null;
        enabled(historyBack, idle && !pane.back.isEmpty());
        enabled(historyForward, idle && !pane.forward.isEmpty());
        enabled(parentButton, idle && pane.location != null && pane.location.ids.size() > 1);
        enabled(newButton, idle && pane.listing != null && (PhoneDirectories.local(pane.location)
                ? IncomingSourceAccess.allFiles() : pane.listing.writable && pane.listing.directory.supports(FLAG_DIR_SUPPORTS_CREATE)));
        locationTitle.setText(pane.path.getText());
        locationTitle.setContentDescription("当前" + (active == 1 ? "上层" : "下层") + "路径：" + pane.path.getText());
        if (pane.listing == null) { storageSummary.setText(pane.loading ? "正在读取…" : ""); return; }
        long folders = pane.listing.entries.stream().filter(FileManagerStore.Entry::directory).count();
        String summary = "文件夹 " + folders + " · 文件 " + (pane.listing.entries.size() - folders);
        if (PhoneDirectories.local(pane.location)) try {
            StatFs storage = new StatFs(Environment.getExternalStorageDirectory().getPath());
            summary += " · 可用 " + Formatter.formatShortFileSize(this, storage.getAvailableBytes())
                    + " / " + Formatter.formatShortFileSize(this, storage.getTotalBytes());
        } catch (RuntimeException unavailable) { summary += " · 存储空间未知"; }
        storageSummary.setText(summary);
    }

    private void enabled(View view, boolean enabled) { view.setEnabled(enabled); view.setAlpha(enabled ? 1 : 0.38f); }

    private FileManagerStackLayout.Bounds stackBounds() {
        int available = body.getHeight() - body.getPaddingTop() - body.getPaddingBottom();
        return FileManagerStackLayout.measure(available, dp(48),
                Math.max(dp(48), panes[1].directory.getMeasuredHeight()),
                Math.max(dp(48), panes[0].directory.getMeasuredHeight()), dp(56), lowerShare);
    }

    private void applyStack() {
        if (body.getHeight() <= 0) return;
        FileManagerStackLayout.Bounds bounds = stackBounds();
        boolean expanded = bounds.lowerList > 0;
        Pane lower = panes[0];
        if (!expanded && lowerContentVisible) {
            rememberScroll(lower);
            lower.collapsedScroll = lower.list.onSaveInstanceState();
            lower.collapsedRevision = lower.rowsRevision;
        }
        lower.content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        setHeight(panes[1].surface, bounds.upper);
        setHeight(lower.surface, bounds.lower);
        boolean opened = expanded && !lowerContentVisible;
        lowerContentVisible = expanded;
        if (opened) {
            if (lower.collapsedScroll != null && lower.collapsedRevision == lower.rowsRevision)
                lower.list.onRestoreInstanceState(lower.collapsedScroll);
            else restoreScroll(lower);
            lower.collapsedScroll = null;
        }
        renderPathBar(lower);
    }

    private void setHeight(View view, int value) {
        LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) view.getLayoutParams();
        if (layout.height != value || layout.weight != 0) { layout.height = value; layout.weight = 0; view.setLayoutParams(layout); }
    }

    private void expandLower() {
        if (!stackBounds().canExpand) {
            message("空间不足", "请先收起键盘或增大窗口，再展开下层目录。"); return;
        }
        lowerShare = expandedLowerShare;
        active = 0; renderMode(); persist(false);
    }

    private void collapseLower() {
        if (lowerShare > 0) expandedLowerShare = lowerShare;
        lowerShare = 0; active = 1; renderMode(); persist(false);
    }

    private View divider() {
        FrameLayout grip = new FrameLayout(this);
        View line = new View(this); line.setBackgroundColor(JianV3.DIVIDER);
        grip.addView(line, new FrameLayout.LayoutParams(-1, dp(1), Gravity.CENTER));
        View handle = new View(this); handle.setBackground(ToolUi.shape(this, JianV3.MUTED, 6, 0));
        grip.addView(handle, new FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER));
        grip.setContentDescription("拖动调整下层目录，点击展开或收起"); grip.setFocusable(true); grip.setClickable(true);
        grip.setOnClickListener(v -> { if (lowerContentVisible) collapseLower(); else expandLower(); });
        grip.setOnTouchListener(new View.OnTouchListener() {
            float startY, startLower;
            int flexible;
            boolean moved;
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = event.getRawY();
                        FileManagerStackLayout.Bounds bounds = stackBounds();
                        startLower = bounds.lowerList; flexible = bounds.flexible; moved = false;
                        view.getParent().requestDisallowInterceptTouchEvent(true); return true;
                    case MotionEvent.ACTION_MOVE:
                        float delta = startY - event.getRawY();
                        if (Math.abs(delta) > ViewConfiguration.get(FileManagerActivity.this).getScaledTouchSlop()) moved = true;
                        if (moved) {
                            lowerShare = FileManagerStackLayout.draggedShare(startLower + delta, flexible, dp(56));
                            applyStack();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        view.getParent().requestDisallowInterceptTouchEvent(false);
                        if (moved) finishResize(); else view.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        view.getParent().requestDisallowInterceptTouchEvent(false);
                        if (moved) finishResize(); return true;
                    default: return false;
                }
            }
        });
        grip.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(ADJUST_UP, "扩大下层目录"));
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(ADJUST_DOWN, "缩小下层目录"));
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(EXPAND_LOWER, "展开下层目录"));
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(COLLAPSE_LOWER, "收起下层目录"));
            }
            @Override public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                if (action == ADJUST_UP || action == ADJUST_DOWN) {
                    FileManagerStackLayout.Bounds bounds = stackBounds();
                    lowerShare = FileManagerStackLayout.draggedShare(bounds.lowerList + (action == ADJUST_UP ? dp(56) : -dp(56)), bounds.flexible, dp(56));
                    applyStack(); finishResize(); return true;
                }
                if (action == EXPAND_LOWER) { expandLower(); return true; }
                if (action == COLLAPSE_LOWER) { collapseLower(); return true; }
                return super.performAccessibilityAction(host, action, arguments);
            }
        });
        return grip;
    }

    private void finishResize() {
        if (lowerShare > 0) expandedLowerShare = lowerShare;
        active = lowerContentVisible ? 0 : 1;
        renderMode(); persist(false);
    }

    private void installLowerActions(View path) {
        path.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(lowerContentVisible ? COLLAPSE_LOWER : EXPAND_LOWER,
                        lowerContentVisible ? "收起下层目录" : "展开下层目录"));
            }
            @Override public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                if (action == EXPAND_LOWER) { expandLower(); return true; }
                if (action == COLLAPSE_LOWER) { collapseLower(); return true; }
                return super.performAccessibilityAction(host, action, arguments);
            }
        });
    }

    private void directoryMenu(View anchor, Pane pane) {
        PopupMenu menu = new PopupMenu(dialogContext, anchor);
        menu.getMenu().add(pane.index == 1 ? "上层目录" : "下层目录").setEnabled(false);
        menuItem(menu, "选择文件夹", () -> pick(pane.index == 0 ? PICK_ONE : PICK_TWO, pane.location));
        menuItem(menu, "手机存储", () -> { chooseActive(pane.index); StorageLevels.openPhone(this); });
        menuItem(menu, "系统根目录 /", () -> StorageLevels.openSystem(this, StorageLevels.ADB));
        menuItem(menu, "文件管理权限等级", () -> StorageLevels.choose(this));
        if (pane.location != null && !pane.loading) menuItem(menu, "刷新目录", () -> load(pane, pane.location, true, false));
        if (pane.listing != null && !pane.loading) {
            if (!pane.query.isEmpty()) menuItem(menu, "清除搜索", () -> updateQuery(pane, ""));
            menuItem(menu, "排序", () -> sort(pane));
        }
        if (!pane.selection.isEmpty()) menuItem(menu, "取消选择", () -> clearSelection(pane));
        menuItem(menu, lowerContentVisible ? "收起下层目录" : "展开下层目录", () -> {
            if (lowerContentVisible) collapseLower(); else expandLower();
        });
        menu.show();
    }

    private void pathClick(Pane pane) {
        chooseActive(pane.index);
        if (pane.index == 0 && !lowerContentVisible) { expandLower(); return; }
        if (pane.loading) return;
        if (PhoneDirectories.local(pane.location) && !IncomingSourceAccess.allFiles()) {
            StorageLevels.openPhone(this); return;
        }
        if (pane.error != null && pane.location != null) { load(pane, pane.location, false, true); return; }
        if (pane.listing == null) {
            int level = StorageLevels.mode(this);
            if (level == StorageLevels.FOLDER) pick(pane.index == 0 ? PICK_ONE : PICK_TWO, pane.location);
            else if (level == StorageLevels.PUBLIC) StorageLevels.openPhone(this);
            else StorageLevels.openSystem(this, level);
            return;
        }
        dialog().setTitle(pane.index == 1 ? "上层路径" : "下层路径").setMessage(path(pane.listing))
                .setPositiveButton("关闭", null).show();
    }

    private void up(Pane pane) {
        chooseActive(pane.index);
        if (pane.location != null && !pane.loading && pane.location.ids.size() > 1)
            load(pane, new FileManagerStore.Location(pane.location.tree, pane.location.ids.subList(0, pane.location.ids.size() - 1)), false, true);
    }

    void showPhone() { load(panes[active], PhoneDirectories.phone(), false, true); }

    void useFolderAccess() {
        for (Pane pane : panes) {
            if (PhoneDirectories.local(pane.location) || PhoneDirectories.local(pane.pendingLocation)) {
                if (pane.signal != null) pane.signal.cancel();
                pane.signal = null;
                pane.pendingLocation = pane.location = null;
                pane.listing = null;
                pane.loading = false;
                pane.error = null;
                pane.query = "";
                pane.selection.clear();
                showPane(pane);
            }
            renderPathBar(pane);
        }
        persist(false);
    }

    private void search() { search(panes[active]); }

    private void search(Pane pane) {
        if (pane.listing == null || pane.loading) { message("搜索当前目录", "请先选择并打开文件夹。"); return; }
        FrameLayout form = new FrameLayout(dialogContext); form.setPadding(dp(20), dp(4), dp(20), 0);
        EditText field = ToolUi.input(this, "文件名"); field.setSingleLine(true); field.setText(pane.query); field.setSelection(field.length());
        form.addView(field, new FrameLayout.LayoutParams(-1, -2));
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { updateQuery(pane, s.toString().trim()); }
            public void afterTextChanged(Editable e) {}
        });
        AlertDialog search = dialog().setTitle(pane.index == 1 ? "搜索上层目录" : "搜索下层目录").setView(form)
                .setNegativeButton("清除", (d, w) -> updateQuery(pane, "")).setPositiveButton("完成", null).create();
        field.requestFocus();
        if (search.getWindow() != null) search.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        search.show();
    }

    private void updateQuery(Pane pane, String query) {
        if (pane.query.equals(query)) return;
        if (pane.query.isEmpty()) rememberScroll(pane);
        pane.query = query; showPane(pane);
    }

    private void sort(Pane pane) {
        dialog().setTitle("排序").setSingleChoiceItems(new String[]{"名称升序", "名称降序", "最近修改", "大小从大到小"}, pane.sort,
                (d, w) -> { rememberScroll(pane); pane.sort = w; showPane(pane); persist(false); d.dismiss(); }).setNegativeButton("关闭", null).show();
    }

    private void pick(int request, FileManagerStore.Location initial) {
        if (operation != null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(FLAG_GRANT_READ_URI_PERMISSION | FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (initial != null && store.grant(initial.tree, false)) intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initial.uri());
        try { startActivityForResult(intent, request); }
        catch (RuntimeException noPicker) { pendingPicker = null; message("无法选择文件夹", "系统没有可用的文件夹选择器。", JianUi.ERROR); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == StorageLevels.REQUEST_PUBLIC) { StorageLevels.publicResult(this); return; }
        if (request != PICK_ONE && request != PICK_TWO && request != PICK_TARGET) return;
        PendingTransfer pending = pendingPicker;
        if (request == PICK_TARGET) pendingPicker = null;
        if (result != RESULT_OK || data == null) return;
        if (request == PICK_TARGET && pending == null) { message("请重新发起操作", "操作状态已重置；未提交文件操作。"); return; }
        Uri tree = data.getData();
        try {
            int mode = data.getFlags() & (FLAG_GRANT_READ_URI_PERMISSION | FLAG_GRANT_WRITE_URI_PERMISSION);
            if (!FileManagerStore.treeUri(tree) || (mode & FLAG_GRANT_READ_URI_PERMISSION) == 0) throw new SecurityException();
            getContentResolver().takePersistableUriPermission(tree, mode);
            if (!store.grant(tree, request == PICK_TARGET)) throw new SecurityException();
            FileManagerStore.Location folder = store.root(tree);
            if (request == PICK_TARGET) {
                readers.execute(() -> {
                    try {
                        FileManagerStore.Listing loaded = store.load(folder, false, null);
                        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) confirm(pending, loaded); });
                    } catch (Exception e) { runOnUiThread(() -> message("无法使用目标目录", "请检查目标文件夹及写入授权。", JianUi.ERROR)); }
                });
            } else {
                Pane pane = panes[request == PICK_ONE ? 0 : 1];
                if (pane.location == null || !tree.equals(pane.location.tree)) pane.scrolls.clear();
                chooseActive(pane.index);
                load(pane, folder, false, true);
            }
        } catch (RuntimeException denied) { message("未获可用授权", "请选择可访问的文件夹；复制或移动的目标需要写入授权。", JianUi.ERROR); }
    }

    private final class Rows extends BaseAdapter {
        final Pane pane;
        List<FileManagerStore.Entry> data = Collections.emptyList();
        Rows(Pane pane) { this.pane = pane; }
        @Override public int getCount() { return data.size(); }
        @Override public FileManagerStore.Entry getItem(int position) { return data.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convert, ViewGroup parent) {
            ItemRow view = convert instanceof ItemRow ? (ItemRow) convert : new ItemRow(pane);
            view.bind(data.get(position)); return view;
        }
    }

    private final class ItemRow extends LinearLayout {
        final Pane pane;
        final ImageView fileIcon, menu;
        final TextView title, details;
        FileManagerStore.Entry entry;
        FileManagerStore.Listing boundListing;
        ItemRow(Pane pane) {
            super(FileManagerActivity.this); this.pane = pane;
            setGravity(Gravity.CENTER_VERTICAL); setMinimumHeight(dp(56)); setPadding(dp(12), 0, 0, 0);
            fileIcon = new ImageView(FileManagerActivity.this); fileIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            fileIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); addView(fileIcon, new LayoutParams(dp(34), dp(34)));
            LinearLayout labels = column(Color.TRANSPARENT); labels.setPadding(dp(10), dp(5), dp(2), dp(5));
            title = label("", 15, JianV3.TEXT); title.setMaxLines(1); title.setEllipsize(TextUtils.TruncateAt.MIDDLE); labels.addView(title);
            details = label("", 12, JianV3.MUTED); details.setMaxLines(1); details.setEllipsize(TextUtils.TruncateAt.END); labels.addView(details);
            addView(labels, new LayoutParams(0, -2, 1));
            menu = (ImageView) icon("more", "文件选项", () -> {}); addView(menu, square());
            menu.setFocusable(false);
            menu.setOnClickListener(v -> {
                if (pane.loading || pane.listing != boundListing) return;
                chooseActive(pane.index);
                if (!pane.selection.isEmpty()) toggleSelection(pane, entry);
                else if (pane.listing != null) itemMenu(v, pane.listing, Collections.singletonList(entry), false, pane.index);
            });
            setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        }

        void bind(FileManagerStore.Entry item) {
            entry = item; boundListing = pane.listing;
            String name = FileManagerStore.label(item.name);
            boolean selecting = !pane.selection.isEmpty();
            boolean selected = pane.selection.contains(item.id);
            FileVisual visual = fileVisual(item);
            fileIcon.setImageDrawable(AppIcons.drawable(FileManagerActivity.this, visual.icon, visual.ink));
            fileIcon.setBackground(ToolUi.shape(FileManagerActivity.this, visual.fill, 8, 0));
            title.setText(name); details.setText(metadata(item));
            details.setVisibility(details.length() == 0 ? View.GONE : View.VISIBLE);
            setBackgroundColor(selected ? JianV3.SELECTION_FILL : Color.TRANSPARENT);
            setSelected(selected);
            if (!selecting) menu.setImageDrawable(AppIcons.drawable(FileManagerActivity.this, "more", JianV3.ICON));
            else if (selected) menu.setImageDrawable(AppIcons.drawable(FileManagerActivity.this, "check_circle", JianV3.ON_SELECTION_FILL));
            else { menu.setImageResource(android.R.drawable.checkbox_off_background); menu.setColorFilter(JianV3.MUTED); }
            if (!selecting || selected) menu.clearColorFilter();
            menu.setContentDescription(!selecting ? "选项：" + name : (selected ? "取消选择：" : "选择：") + name);
            menu.setTooltipText(menu.getContentDescription()); menu.setSelected(selected);
        }
    }

    /** Visual format hints only; opening and permission decisions keep their existing routing. */
    private enum FileVisual {
        FOLDER("folder", JianV3.FILES_INK, JianV3.FILES_FILL),
        WORD("file", JianV3.DOCUMENT_INK, JianV3.DOCUMENT_FILL),
        PDF("pdf", JianUi.ERROR, JianUi.ERROR_CONTAINER),
        TABLE("table", JianUi.SUCCESS, JianUi.SUCCESS_CONTAINER),
        SLIDES("preview", JianUi.WARNING, JianUi.WARNING_CONTAINER),
        CODE("code", JianV3.VIDEO_INK, JianV3.VIDEO_FILL),
        IMAGE("image", JianV3.FILES_INK, JianV3.FILES_FILL),
        VIDEO("video", JianV3.VIDEO_INK, JianV3.VIDEO_FILL),
        AUDIO("player", JianV3.VIDEO_INK, JianV3.VIDEO_FILL),
        ARCHIVE("package", JianV3.DOWNLOAD_INK, JianV3.DOWNLOAD_FILL),
        TEXT("file", JianV3.SYSTEM_INK, JianV3.SYSTEM_FILL);

        final String icon;
        final int ink, fill;
        FileVisual(String icon, int ink, int fill) { this.icon = icon; this.ink = ink; this.fill = fill; }
    }

    private FileVisual fileVisual(FileManagerStore.Entry entry) {
        if (entry.directory()) return FileVisual.FOLDER;
        if (video(entry)) return FileVisual.VIDEO;
        String name = entry.name.toLowerCase(Locale.ROOT);
        String extension = name.substring(name.lastIndexOf('.') + 1);
        switch (extension) {
            case "doc": case "docx": case "odt": case "rtf": return FileVisual.WORD;
            case "pdf": return FileVisual.PDF;
            case "xls": case "xlsx": case "ods": case "csv": case "tsv": return FileVisual.TABLE;
            case "ppt": case "pptx": case "odp": return FileVisual.SLIDES;
            case "md": case "markdown": case "json": case "xml": case "yaml": case "yml":
            case "html": case "htm": case "css": case "js": case "ts": case "jsx": case "tsx":
            case "java": case "kt": case "py": case "c": case "cpp": case "h": case "sh":
            case "sql": case "toml": return FileVisual.CODE;
            case "zip": case "jar": case "apk": case "apks": case "tar": case "gz": case "tgz":
            case "7z": case "rar": return FileVisual.ARCHIVE;
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic":
            case "heif": case "avif": return FileVisual.IMAGE;
            case "mp3": case "m4a": case "aac": case "flac": case "wav": case "ogg": return FileVisual.AUDIO;
        }
        String mime = entry.mime.toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/")) return FileVisual.IMAGE;
        if (mime.startsWith("audio/")) return FileVisual.AUDIO;
        if (mime.equals("application/pdf")) return FileVisual.PDF;
        if (mime.contains("word") || mime.contains("opendocument.text")) return FileVisual.WORD;
        if (mime.contains("spreadsheet") || mime.contains("excel")) return FileVisual.TABLE;
        if (mime.contains("presentation") || mime.contains("powerpoint")) return FileVisual.SLIDES;
        return FileVisual.TEXT;
    }

    private String metadata(FileManagerStore.Entry entry) {
        String size = !entry.directory() && entry.bytes >= 0 ? Formatter.formatShortFileSize(this, entry.bytes) : "";
        String modified = entry.modified > 0 ? dateFormat.format(new Date(entry.modified)) : "";
        return size.isEmpty() ? modified : modified.isEmpty() ? size : size + " · " + modified;
    }

    private void rowClick(Pane pane, FileManagerStore.Entry entry) {
        if (pane.loading || pane.listing == null) return;
        chooseActive(pane.index);
        if (!pane.selection.isEmpty()) { toggleSelection(pane, entry); return; }
        if (entry.directory()) {
            if (pane.location.ids.size() >= MAX_DEPTH || pane.location.ids.contains(entry.id)) { message("无法进入目录", "目录路径过深或出现了循环。", JianUi.ERROR); return; }
            List<String> ids = new ArrayList<>(pane.location.ids); ids.add(entry.id);
            load(pane, new FileManagerStore.Location(pane.location.tree, ids), false, true);
            return;
        }
        Uri uri = pane.location.document(entry.id);
        if (PhoneDirectories.local(pane.location)) { openLocal(entry, false); return; }
        try {
            if (video(entry)) ModuleRegistry.open(this, "player", uri, entry.mime.startsWith("video/") ? entry.mime : "video/*");
            else ViewerEntry.open(this, uri, entry.mime);
        } catch (RuntimeException e) { message("无法打开文件", "请检查文件是否仍可访问。", JianUi.ERROR); }
    }

    private static boolean video(FileManagerStore.Entry entry) {
        return entry.mime.startsWith("video/") || entry.name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mkv|mov|webm|ts|m4v|3gp|avi|mpeg|mpg|flv)$");
    }

    private void openLocal(FileManagerStore.Entry entry, boolean move) {
        java.io.File f = new java.io.File(entry.id);
        try {
            if (PhoneDirectories.publicFile(f) && "application/octet-stream".equals(entry.mime) && f.canRead()) {
                startActivity(new Intent(this, IncomingFileActivity.Internal.class).setAction(Intent.ACTION_VIEW)
                        .putExtra(IncomingFileActivity.PUBLIC_PATH, f.getPath())
                        .putExtra(IncomingFileActivity.SHOW_MOVE, move));
                return;
            }
        } catch (RuntimeException | java.io.IOException ignored) { }
        dialog().setTitle(FileManagerStore.label(entry.name)).setMessage("此文件不支持在此打开。")
                .setPositiveButton("在系统文件夹打开", (d,w) -> PhoneDirectories.openSystem(this, PhoneDirectories.hint(f.getParentFile())))
                .setNegativeButton("关闭", null).show();
    }

    private void toggleSelection(Pane pane, FileManagerStore.Entry item) {
        if (pane.loading || pane.listing == null) return;
        if (!pane.selection.toggle(item)) { message("已达多选上限", "一次最多选择 500 项。"); return; }
        renderSelection(pane);
    }

    private void selectAll(Pane pane) {
        if (pane.loading || pane.listing == null || pane.selection.isEmpty()) return;
        if (!pane.selection.includeAll(pane.rows.data)) {
            message("超出多选上限", "一次最多选择 500 项。请取消部分已选项或缩小搜索范围。"); return;
        }
        renderSelection(pane);
    }

    private void clearSelection(Pane pane) { pane.selection.clear(); renderSelection(pane); }

    private void renderSelection(Pane pane) {
        rememberScroll(pane); pane.rows.notifyDataSetChanged();
        if (pane.index != 0 || lowerContentVisible) restoreScroll(pane);
        renderPathBar(pane);
    }

    private void renderPathBar(Pane pane) {
        boolean selecting = !pane.selection.isEmpty();
        boolean current = pane.index == active;
        String side = pane.index == 1 ? "上层" : "下层";
        int level = StorageLevels.mode(this);
        String title = pane.listing == null ? (level == StorageLevels.PUBLIC ? "手机存储" : level >= StorageLevels.ROOT ? "系统根目录 /" : "选择文件夹") : path(pane.listing);
        FileManagerStore.Location displayed = pane.pendingLocation != null ? pane.pendingLocation : pane.location;
        if (PhoneDirectories.local(displayed)) title = FileManagerStore.label(displayed.id());
        if (pane.location != null && pane.error != null) title = PhoneDirectories.local(pane.location) ? FileManagerStore.label(pane.location.id()) : "目录无法读取";
        pane.path.setText(title);
        pane.path.setContentDescription(side + "目录：" + title
                + (pane.index == 0 && !lowerContentVisible ? "，点击展开" : "，点击查看完整路径"));
        pane.path.setSelected(current);
        pane.directory.setBackgroundColor(current ? JianV3.FILES_FILL : JianV3.GROUP);
        pane.path.setTextColor(current ? JianV3.FILES_INK : JianV3.TEXT);
        pane.count.setText(selecting ? "已选 " + pane.selection.size() : pane.listing == null ? "" : pane.rows.data.size() + " 项");
        pane.count.setTextColor(selecting ? JianV3.ON_SELECTION_FILL : current ? JianV3.FILES_INK : JianV3.MUTED);
        pane.count.setContentDescription(selecting ? side + "已选 " + pane.selection.size() + " 项" : pane.count.getText());
        pane.parent.setImageDrawable(AppIcons.drawable(this, selecting ? "close" : "back", JianV3.ICON));
        String parentAction = side + (selecting ? "取消选择" : "上一级");
        pane.parent.setContentDescription(parentAction); pane.parent.setTooltipText(parentAction);
        pane.parent.setEnabled(selecting || !pane.loading && pane.location != null && pane.location.ids.size() > 1);
        pane.all.setVisibility(selecting ? View.VISIBLE : View.GONE);
        pane.batch.setVisibility(selecting ? View.VISIBLE : View.GONE);
        pane.all.setEnabled(!pane.loading && pane.listing != null);
        pane.batch.setEnabled(!pane.loading && pane.listing != null);
        if (current) renderNavigation();
    }

    private static final class PendingTransfer {
        final FileManagerStore.Listing source;
        final List<FileManagerStore.Entry> items;
        final FileManagerStore.Action action;
        final int sourceIndex;
        final boolean batch;
        PendingTransfer(FileManagerStore.Listing source, List<FileManagerStore.Entry> items, FileManagerStore.Action action,
                        int sourceIndex, boolean batch) {
            this.source = source; this.items = Collections.unmodifiableList(new ArrayList<>(items)); this.action = action;
            this.sourceIndex = sourceIndex; this.batch = batch;
        }
    }

    private void itemMenu(View anchor, FileManagerStore.Listing source, List<FileManagerStore.Entry> items, boolean batch, int sourceIndex) {
        if (items.isEmpty() || operation != null) return;
        PopupMenu menu = new PopupMenu(dialogContext, anchor);
        if (PhoneDirectories.local(source.location)) {
            Pane otherPane = panes[1 - sourceIndex];
            FileManagerStore.Listing other = otherPane.loading ? null : otherPane.listing;
            if (IncomingSourceAccess.allFiles()) {
                if (other != null && PhoneDirectories.local(other.location) && other.writable
                        && !source.location.sameDirectory(other.location)) {
                    menuItem(menu, "复制到另一窗口", () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.COPY, sourceIndex, batch), other));
                    if (source.writable) menuItem(menu, "移动到另一窗口", () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.MOVE, sourceIndex, batch), other));
                }
                menuItem(menu, "复制到…", () -> choosePhoneTarget(new PendingTransfer(source, items, FileManagerStore.Action.COPY, sourceIndex, batch)));
                if (source.writable) menuItem(menu, "移动到…", () -> choosePhoneTarget(new PendingTransfer(source, items, FileManagerStore.Action.MOVE, sourceIndex, batch)));
                if (!batch && items.size() == 1 && source.writable)
                    menuItem(menu, "重命名", () -> editName(source, items.get(0), false));
                if (source.writable) menuItem(menu, "删除…", JianUi.ERROR,
                        () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.DELETE, sourceIndex, batch), null));
            }
            if (!batch && items.size() == 1) {
                var item = items.get(0);
                if ("application/octet-stream".equals(item.mime)) {
                    menuItem(menu, "文件操作", () -> openLocal(item, false));
                }
                menuItem(menu, "属性", () -> properties(source, item));
            }
            menuItem(menu, "在系统文件夹打开", () -> PhoneDirectories.openSystem(this, PhoneDirectories.hint(new java.io.File(source.location.id()))));
            menu.show(); return;
        }
        Pane otherPane = panes[1 - sourceIndex];
        FileManagerStore.Listing other = otherPane.loading ? null : otherPane.listing;
        boolean copy = items.stream().allMatch(FileManagerStore.Entry::streamable);
        boolean move = source.writable && copy && items.stream().allMatch(item -> item.supports(FLAG_SUPPORTS_MOVE));
        if (other != null && !source.location.sameDirectory(other.location)) {
            boolean canWrite = !PhoneDirectories.local(other.location) && other.writable && other.directory.supports(FLAG_DIR_SUPPORTS_CREATE);
            if (copy && canWrite) menuItem(menu, "复制到另一窗口", () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.COPY, sourceIndex, batch), other));
            if (move && canWrite && source.location.tree.getAuthority().equals(other.location.tree.getAuthority()))
                menuItem(menu, "移动到另一窗口", () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.MOVE, sourceIndex, batch), other));
            else if (move) menu.getMenu().add("另一窗口不可移动（跨提供方或只读）").setEnabled(false);
        }
        if (copy) menuItem(menu, "复制到…", () -> chooseTarget(new PendingTransfer(source, items, FileManagerStore.Action.COPY, sourceIndex, batch)));
        else menu.getMenu().add("所选项暂不支持复制或移动").setEnabled(false);
        if (move) menuItem(menu, "移动到…", () -> chooseTarget(new PendingTransfer(source, items, FileManagerStore.Action.MOVE, sourceIndex, batch)));
        if (!move && copy && !batch) menuItem(menu, "移动到…", () -> startActivity(new Intent(this, IncomingFileActivity.Internal.class)
                .setAction(Intent.ACTION_VIEW).setData(source.location.document(items.get(0).id))
                .putExtra(IncomingFileActivity.SHOW_MOVE, true)));
        if (store.grant(source.location.tree, false)
                && items.stream().allMatch(item -> !item.supports(FLAG_VIRTUAL_DOCUMENT))) {
            // Capture this menu's source tree and identities, never the later active pane or selection.
            Uri sourceTree = source.location.tree;
            List<Uri> sources = new ArrayList<>();
            for (FileManagerStore.Entry item : items) sources.add(source.location.document(item.id));
            List<Uri> fixedSources = Collections.unmodifiableList(sources);
            menuItem(menu, "压缩…", () -> openArchive(sourceTree, () -> ArchiveEntry.create(this, fixedSources, sourceTree)));
            if (!batch && items.size() == 1 && extractableArchive(items.get(0))) {
                Uri archive = fixedSources.get(0);
                menuItem(menu, "解压…", () -> openArchive(sourceTree, () -> ArchiveEntry.extract(this, archive, sourceTree)));
            }
        }
        if (!batch) {
            FileManagerStore.Entry item = items.get(0);
            if (source.writable && item.supports(FLAG_SUPPORTS_RENAME)) menuItem(menu, "重命名", () -> editName(source, item, false));
            String wordMime = wordMime(item);
            if (wordMime != null) menuItem(menu, "转 PDF", () -> ModuleRegistry.open(this, "pdf", source.location.document(item.id), wordMime));
            menuItem(menu, "属性", () -> properties(source, item));
        }
        if (source.writable && items.stream().allMatch(item -> item.supports(FLAG_SUPPORTS_DELETE)))
            menuItem(menu, "删除…", JianUi.ERROR, () -> confirm(new PendingTransfer(source, items, FileManagerStore.Action.DELETE, sourceIndex, batch), null));
        if (menu.getMenu().size() == 0) menu.getMenu().add("没有可用的批量操作").setEnabled(false);
        menu.show();
    }

    private static boolean extractableArchive(FileManagerStore.Entry item) {
        if (!item.streamable()) return false;
        String name = item.name.toLowerCase(Locale.ROOT);
        if (name.endsWith(".zip") || name.endsWith(".7z") || name.endsWith(".rar")) return true;
        String mime = item.mime.toLowerCase(Locale.ROOT);
        return mime.equals("application/zip") || mime.equals("application/x-zip-compressed")
                || mime.equals("application/x-7z-compressed") || mime.equals("application/vnd.rar")
                || mime.equals("application/x-rar-compressed");
    }

    private void openArchive(Uri sourceTree, Runnable launch) {
        if (operation != null || isFinishing() || isDestroyed()) return;
        if (!store.grant(sourceTree, false)) {
            message("目录授权已失效", "请重新选择来源文件夹，再发起压缩或解压。", JianUi.ERROR); return;
        }
        try { launch.run(); }
        catch (RuntimeException unavailable) { message("无法打开压缩工具", "请检查文件与目录授权，或更新应用后重试。", JianUi.ERROR); }
    }

    private static String wordMime(FileManagerStore.Entry item) {
        if (!item.streamable()) return null;
        String name = item.name.toLowerCase(Locale.ROOT);
        if (name.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (name.endsWith(".doc")) return "application/msword";
        return null;
    }

    private void chooseTarget(PendingTransfer pending) {
        pendingPicker = pending;
        pick(PICK_TARGET, null);
    }

    private void choosePhoneTarget(PendingTransfer pending) {
        java.io.File initial = new java.io.File(pending.source.location.id());
        PhoneFileMove.chooseFolder(this, dialogContext, readers, initial, folder -> {
            readers.execute(() -> {
                try {
                    FileManagerStore.Listing target = PhoneDirectories.list(PhoneDirectories.locationForPhone(folder), null);
                    runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) confirm(pending, target); });
                } catch (Exception failure) {
                    runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) message("无法使用目标目录", "请检查目录和存储权限。", JianUi.ERROR); });
                }
            });
        });
    }

    private void createMenu() {
        Pane pane = panes[active];
        if (pane.loading || pane.listing == null || operation != null) return;
        FileManagerStore.Listing source = pane.listing;
        PopupMenu menu = new PopupMenu(dialogContext, newButton);
        menuItem(menu, "新建文件夹", () -> editName(source, null, true));
        menuItem(menu, "新建文件", () -> editName(source, null, false));
        menu.show();
    }

    private void editName(FileManagerStore.Listing source, FileManagerStore.Entry item, boolean directory) {
        if (operation != null) return;
        String title = item != null ? "重命名" : directory ? "新建文件夹" : "新建文件";
        EditText field = ToolUi.input(this, directory ? "文件夹名称" : "名称");
        field.setSingleLine(true);
        if (item != null) { field.setText(item.name); field.selectAll(); }
        FrameLayout form = new FrameLayout(dialogContext);
        form.setPadding(dp(20), dp(8), dp(20), 0);
        form.addView(field, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog entry = dialog().setTitle(title).setView(form).setNegativeButton("取消", null)
                .setPositiveButton("确定", null).create();
        entry.setOnShowListener(ignored -> entry.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name;
            try { name = PhoneFileActions.name(field.getText().toString()); }
            catch (java.io.IOException invalid) { field.setError(invalid.getMessage()); return; }
            entry.dismiss();
            FileManagerStore.Control control = new FileManagerStore.Control();
            if (!MUTATION_RUNNING.compareAndSet(false, true)) { message("文件操作仍在进行", "请等待当前操作完成。"); return; }
            operation = control; renderNavigation();
            writer.execute(() -> {
                String error = null;
                try {
                    control.commit();
                    if (PhoneDirectories.local(source.location)) {
                        PhoneFileActions files = phoneActions(control);
                        if (item == null) files.create(java.nio.file.Paths.get(source.location.id()), name, directory);
                        else { verifyPhoneItem(source, item); files.rename(java.nio.file.Paths.get(item.id), name); }
                    } else store.edit(source, item, name, directory);
                } catch (Exception failure) { error = failure instanceof java.io.IOException ? failure.getMessage() : "目录不可写或授权已改变。"; }
                finally { control.endCommit(); MUTATION_RUNNING.set(false); }
                String failure = error;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    operation = null;
                    for (Pane pane : panes) if (related(pane, source, item == null ? Collections.emptyList() : Collections.singletonList(item), null))
                        load(pane, pane.location, true, false);
                    renderNavigation();
                    if (!isFinishing()) {
                        if (failure == null) android.widget.Toast.makeText(this, title + "完成", android.widget.Toast.LENGTH_SHORT).show();
                        else message(title + "失败", failure, JianUi.ERROR);
                    }
                });
            });
        }));
        entry.show();
    }

    private PhoneFileActions phoneActions(FileManagerStore.Control control) throws java.io.IOException {
        return new PhoneFileActions(Environment.getExternalStorageDirectory().toPath(), () -> {
            control.check();
            if (!IncomingSourceAccess.allFiles()) throw new java.io.IOException("手机存储授权已撤销。");
        });
    }

    private boolean related(Pane pane, FileManagerStore.Listing source, List<FileManagerStore.Entry> items,
            FileManagerStore.Listing target) {
        if (pane.location == null) return false;
        if (pane.location.sameDirectory(source.location) || target != null && pane.location.sameDirectory(target.location)) return true;
        if (!pane.location.tree.getAuthority().equals(source.location.tree.getAuthority())) return false;
        for (FileManagerStore.Entry item : items) if (item.directory() && pane.location.ids.contains(item.id)) return true;
        return false;
    }

    private void verifyPhoneItem(FileManagerStore.Listing source, FileManagerStore.Entry item) throws java.io.IOException {
        FileManagerStore.Listing now = PhoneDirectories.list(source.location, null);
        FileManagerStore.Entry fresh = now.entries.stream().filter(e -> e.id.equals(item.id)).findFirst().orElse(null);
        if (fresh == null || !item.sameSnapshot(fresh)) throw new java.io.IOException("来源已改变，请刷新后重新选择。");
    }

    private FileManagerStore.Result executePhone(PendingTransfer pending, FileManagerStore.Listing target,
            FileManagerStore.Control control, FileManagerStore.Progress progress) {
        int done = 0;
        String verb = FileManagerStore.verb(pending.action);
        try {
            PhoneFileActions files = phoneActions(control);
            if (pending.items.isEmpty() || pending.items.size() > FileManagerStore.SELECTION_LIMIT)
                throw new java.io.IOException("无可操作的选中项。");
            java.nio.file.Path folder = target == null ? null : files.require(java.nio.file.Paths.get(target.location.id()), true);
            if (target != null && (!PhoneDirectories.local(target.location) || pending.source.location.sameDirectory(target.location)))
                throw new java.io.IOException("请选择不同的手机存储目录。");
            // Preflight the whole batch before committing the first destructive operation.
            for (FileManagerStore.Entry item : pending.items) {
                verifyPhoneItem(pending.source, item);
                files.require(java.nio.file.Paths.get(item.id), false);
                if (folder != null && java.nio.file.Files.exists(folder.resolve(item.name), java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    throw new java.io.IOException("目标已有同名项：" + FileManagerStore.label(item.name));
            }
            long[] lastUpdate = {0};
            for (FileManagerStore.Entry item : pending.items) {
                control.check(); verifyPhoneItem(pending.source, item);
                java.nio.file.Path path = java.nio.file.Paths.get(item.id);
                int completed = done;
                progress.update(done, pending.items.size(), 0, item.bytes);
                if (pending.action == FileManagerStore.Action.COPY) {
                    files.copy(path, folder, bytes -> {
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (now - lastUpdate[0] >= 150) {
                            progress.update(completed, pending.items.size(), bytes, item.bytes); lastUpdate[0] = now;
                        }
                    });
                } else {
                    control.commit();
                    try {
                        if (pending.action == FileManagerStore.Action.MOVE) files.move(path, folder, item.name);
                        else files.delete(path);
                    } finally { control.endCommit(); }
                }
                done++;
            }
            return new FileManagerStore.Result(FileManagerStore.Outcome.SUCCESS, verb + "完成：" + done + " 项。");
        } catch (Exception failure) {
            boolean stopped = failure instanceof FileManagerStore.Stopped;
            String reason = failure instanceof java.io.IOException ? failure.getMessage() : "读写失败或存储空间不足。";
            return new FileManagerStore.Result(stopped ? FileManagerStore.Outcome.STOPPED : FileManagerStore.Outcome.ERROR,
                    verb + "未全部完成（" + done + "/" + pending.items.size() + "）：" + (reason == null ? "已停止。" : reason)
                    + (pending.action == FileManagerStore.Action.COPY ? "\n原文件保留；目标可能留下未完成项，请检查。" : "\n请刷新来源和目标查看实际结果。"));
        }
    }

    private void properties(FileManagerStore.Listing source, FileManagerStore.Entry item) {
        String meta = metadata(item);
        dialog().setTitle("属性").setMessage(FileManagerStore.label(item.name) + "\n\n所在目录：" + path(source)
                + "\n类型：" + (item.directory() ? "文件夹" : FileManagerStore.label(item.mime)) + (meta.isEmpty() ? "" : "\n" + meta))
                .setPositiveButton("关闭", null).show();
    }

    private void confirm(PendingTransfer pending, FileManagerStore.Listing target) {
        if (operation != null) return;
        FileManagerStore.Action action = pending.action;
        String verb = FileManagerStore.verb(action);
        if (target != null) {
            String problem = pending.source.location.sameDirectory(target.location) ? "来源与目标是同一个目录。"
                    : !target.writable || !target.directory.supports(FLAG_DIR_SUPPORTS_CREATE) ? "目标目录不可写。"
                    : action == FileManagerStore.Action.MOVE && !pending.source.location.tree.getAuthority().equals(target.location.tree.getAuthority())
                        ? "两个目录来自不同文件提供方，可另行选择复制。" : null;
            if (problem != null) { message(verb + "不可用", problem, JianUi.WARNING); return; }
        }
        String subject = pending.items.size() == 1 ? "「" + FileManagerStore.label(pending.items.get(0).name) + "」" : pending.items.size() + " 个已选项";
        String details = subject + (pending.sourceIndex == 1 ? "\n来源（上层）：" : "\n来源（下层）：") + path(pending.source);
        if (target != null) details += "\n目标：" + path(target)
                + (action == FileManagerStore.Action.COPY ? "\n原文件会保留。遇到同名项时停止。"
                : PhoneDirectories.local(pending.source.location) ? "\n移动后原位置不再保留。遇到同名项时停止。" : "\n移动由文件提供方执行。遇到同名项时停止。");
        else details += "\n\n删除不可撤销。删除文件夹也会删除其中的内容。";
        AlertDialog confirmation = dialog().setTitle(verb + "确认").setMessage(details).setNegativeButton("取消", null)
                .setPositiveButton("确认" + verb, (d, w) -> execute(pending, target)).show();
        if (action == FileManagerStore.Action.DELETE) confirmation.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(JianUi.ERROR);
    }

    private void execute(PendingTransfer pending, FileManagerStore.Listing target) {
        if (operation != null) return;
        if (!MUTATION_RUNNING.compareAndSet(false, true)) {
            message("文件操作仍在进行", "上一次操作还在等待文件提供方返回，请稍后刷新目录。", JianUi.WARNING); return;
        }
        FileManagerStore.Control control = new FileManagerStore.Control(); operation = control;
        renderNavigation();
        String verb = FileManagerStore.verb(pending.action);
        LinearLayout content = column(Color.TRANSPARENT); content.setPadding(dp(24), dp(12), dp(24), dp(4));
        TextView description = label("正在核对目录与权限…", 14, JianUi.WARNING); content.addView(description);
        description.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearProgressIndicator bar = new LinearProgressIndicator(dialogContext);
        bar.setIndicatorColor(JianV3.PROGRESS);
        bar.setTrackColor(JianV3.PROGRESS_TRACK);
        bar.setMax(1000); bar.setIndeterminate(true); content.addView(bar, new LinearLayout.LayoutParams(-1, dp(16)));
        AlertDialog progress = dialog().setTitle("正在" + verb).setView(content).setCancelable(false).setNegativeButton("停止", null).show();
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            description.setText(control.cancel() ? "已请求停止，正在等待当前读写结束…" : "当前操作已提交，等待提供方返回；不再继续其余项。");
            description.setTextColor(JianUi.WARNING);
            v.setEnabled(false);
        });
        writer.execute(() -> {
            FileManagerStore.Result result;
            FileManagerStore.Progress updates =
                    (done, total, copied, bytes) -> runOnUiThread(() -> {
                        if (isDestroyed() || operation != control || !progress.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled()) return;
                        String transfer = bytes == -2 ? " · 正在校验目标" : copied > 0 ? " · " + Formatter.formatShortFileSize(this, copied) : "";
                        description.setText("已完成 " + done + "/" + total + " 项" + transfer);
                        description.setTextColor(JianV3.TEXT);
                        boolean determined = bytes > 0 && pending.action == FileManagerStore.Action.COPY;
                        bar.setIndeterminate(!determined);
                        if (determined) bar.setProgress((int) Math.min(1000, copied * 1000.0 / bytes));
                    });
            try { result = PhoneDirectories.local(pending.source.location)
                    ? executePhone(pending, target, control, updates)
                    : store.execute(pending.action, pending.source, pending.items, target, control, updates); }
            finally { MUTATION_RUNNING.set(false); }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                operation = null; progress.dismiss();
                Pane sourcePane = panes[pending.sourceIndex];
                if (pending.batch && sourcePane.listing != null && sourcePane.listing.location.sameScope(pending.source.location)) {
                    sourcePane.selection.removeSubmitted(pending.items);
                    renderSelection(sourcePane);
                }
                for (Pane pane : panes) if (related(pane, pending.source, pending.items, target)) load(pane, pane.location, true, false);
                if (!isFinishing()) {
                    int color = result.outcome == FileManagerStore.Outcome.SUCCESS ? JianUi.SUCCESS
                            : result.outcome == FileManagerStore.Outcome.STOPPED ? JianUi.WARNING : JianUi.ERROR;
                    message(verb + "结果", result.message, color);
                }
            });
        });
    }

    @Override public void onBackPressed() {
        if (operation != null) return;
        Pane pane = panes[active];
        if (!pane.selection.isEmpty()) { clearSelection(pane); return; }
        if (!pane.query.isEmpty()) { updateQuery(pane, ""); return; }
        if (!pane.back.isEmpty()) { history(pane, -1); return; }
        if (pane.error != null && pane.location != null && pane.location.ids.size() > 1) { up(pane); return; }
        super.onBackPressed();
    }

    @Override protected void onResume() {
        super.onResume();
        for (Pane pane : panes) renderPathBar(pane);
        if (resumedOnce && operation == null) for (Pane pane : panes) {
            if (pane.location == null && StorageLevels.preferPhone(this)) load(pane, PhoneDirectories.phone(), false, true);
            else if (!pane.loading && pane.location != null && (PhoneDirectories.local(pane.location) || pane.error != null || !pane.selection.isEmpty())) load(pane, pane.location, true, false);
        }
        resumedOnce = true;
    }

    @Override protected void onPause() { persist(true); super.onPause(); }

    @Override protected void onDestroy() {
        for (Pane pane : panes) if (pane.signal != null) pane.signal.cancel();
        readers.shutdownNow();
        if (operation != null) operation.cancel();
        writer.shutdown();
        super.onDestroy();
    }

    private String path(FileManagerStore.Listing listing) {
        List<String> names = new ArrayList<>();
        for (String part : listing.names) names.add(FileManagerStore.label(part));
        return TextUtils.join(" / ", names);
    }

    private void menuItem(PopupMenu menu, String title, Runnable click) {
        menu.getMenu().add(title).setOnMenuItemClickListener(item -> { click.run(); return true; });
    }
    private void menuItem(PopupMenu menu, String title, int color, Runnable click) {
        menu.getMenu().add(colored(title, color)).setOnMenuItemClickListener(item -> { click.run(); return true; });
    }
    private CharSequence colored(String text, int color) {
        SpannableString styled = new SpannableString(text);
        styled.setSpan(new ForegroundColorSpan(color), 0, styled.length(), 0);
        return styled;
    }
    private MaterialAlertDialogBuilder dialog() { return new MaterialAlertDialogBuilder(dialogContext); }
    private void message(String title, String detail) { if (!isFinishing() && !isDestroyed()) dialog().setTitle(title).setMessage(detail).setPositiveButton("知道了", null).show(); }
    private void message(String title, String detail, int color) {
        if (!isFinishing() && !isDestroyed()) dialog().setTitle(title).setMessage(colored(detail, color)).setPositiveButton("知道了", null).show();
    }
    private int dp(int value) { return ToolUi.dp(this, value); }
    private LinearLayout.LayoutParams square() { return new LinearLayout.LayoutParams(dp(48), dp(48)); }
    private LinearLayout row() { LinearLayout value = new LinearLayout(this); value.setGravity(Gravity.CENTER_VERTICAL); value.setMinimumHeight(dp(48)); return value; }
    private LinearLayout column(int color) { LinearLayout value = new LinearLayout(this); value.setOrientation(LinearLayout.VERTICAL); value.setBackgroundColor(color); return value; }
    private TextView label(String value, int sp, int color) { TextView view = ToolUi.text(this, value, sp); view.setTextColor(color); return view; }
    private TextView heading(String value, int sp) {
        TextView view = label(value, sp, JianV3.TEXT); view.setTypeface(null, Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }
    private TextView textAction(String label, Runnable action) {
        TextView button = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label); button.setTextSize(14); button.setTextColor(JianV3.TEXT); button.setAllCaps(false);
        button.setMinimumWidth(0); button.setMinWidth(0); button.setMinimumHeight(dp(48));
        button.setPadding(dp(8), 0, dp(8), 0); button.setBackground(ripple(Color.TRANSPARENT, 8));
        button.setOnClickListener(v -> action.run()); return button;
    }
    private View icon(String key, String description, Runnable action) {
        android.widget.ImageButton icon = AppIcons.button(this, key, description, action);
        icon.setImageDrawable(AppIcons.drawable(this, key, JianV3.ICON));
        icon.setImageTintList(null);
        icon.setBackground(ripple(Color.TRANSPARENT, 12));
        return icon;
    }
    private RippleDrawable ripple(int color, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, ToolUi.shape(this, JianV3.SELECTION_FILL, radius, JianV3.SELECTION));
        states.addState(new int[]{}, ToolUi.shape(this, color, radius, 0));
        return new RippleDrawable(ColorStateList.valueOf(0x16000000), states, ToolUi.shape(this, Color.WHITE, radius, 0));
    }
}
