package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

import cn.jianapp.viewer.core.TextPager;
import cn.jianapp.viewer.R;

/**
 * Lightweight editor for new text templates and read-only source copies.
 * The source content URI is never stored or opened for writing.
 */
@SuppressWarnings("deprecation")
public final class TextEditorActivity extends Activity {
    private static final String EXTRA_MODE = "cn.jianapp.viewer.editor.MODE";
    private static final String EXTRA_EXTENSION = "cn.jianapp.viewer.editor.EXTENSION";
    private static final String EXTRA_NAME = "cn.jianapp.viewer.editor.NAME";
    private static final String EXTRA_MIME = "cn.jianapp.viewer.editor.MIME";
    private static final String EXTRA_DRAFT_ID = "cn.jianapp.viewer.editor.DRAFT_ID";
    private static final String STATE_DRAFT_ID = "editor.draftId";
    private static final String STATE_SOURCE_URI = "editor.sourceUri";
    private static final String STATE_PENDING_SNAPSHOT = "editor.pendingSnapshot";
    private static final String MODE_CREATE = "create";
    private static final String MODE_EDIT = "edit";
    private static final String MODE_RESUME = "resume";
    private static final int REQUEST_CREATE_DOCUMENT = 941;
    private static final int MAX_SOURCE_BYTES = 1024 * 1024;
    private static final int MAX_CHARS = TextDraftStore.MAX_CONTENT_CHARS;
    private static final long AUTOSAVE_DELAY_MS = 900;

    private final ExecutorService io = Executors.newSingleThreadExecutor(
            task -> new Thread(task, "text-editor-io"));
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final CancellationSignal loadSignal = new CancellationSignal();
    private final CancellationSignal exportSignal = new CancellationSignal();
    private final Object exportLock = new Object();
    private final Runnable autoSave = () -> saveDraftNow(true);

    private EditText editor;
    private TextView title, metadata, status, counter, headerSave, saveButton, viewButton;
    private LinearLayout editorRoot, editorBody, editorActions, actionRow;
    private ScrollView bodyViewport, statusViewport;
    private TextView toolbarTitle;
    private boolean compactLayout;
    private boolean editorLayoutQueued;
    private boolean editorFocusIntent;
    private boolean restoreResizeFocus;
    private long resizeFocusDeadline;
    private int resizeSelectionStart, resizeSelectionEnd;
    private final Rect resizeFocusGeometry = new Rect();
    private final ViewTreeObserver.OnGlobalFocusChangeListener resizeFocusListener = this::onEditorFocusChanged;
    private final Runnable restoreEditorFocus = this::restoreFocusAfterImeResize;
    private final Runnable updateEditorLayout = () -> {
        editorLayoutQueued = false;
        if (this.dead || isDestroyed() || editorRoot == null) return;
        // A child layout callback may run before the parent's remaining children are laid
        // out. Never change actionRow's orientation/baseline measurement mode in that pass.
        if (editorRoot.isInLayout()) { scheduleEditorLayout(); return; }
        fitEditorLayout();
    };
    private Future<?> loadFuture, exportFuture;
    private String draftId, name, extension, mime;
    private volatile Uri sourceUri;
    private Uri pendingSaveUri, lastSavedUri;
    private String lastSavedMime;
    private long lastDraftSavedAt, lastDraftFailureAt, lastLimitNoticeAt;
    private long sessionRevision;
    private int generation;
    private boolean settingText, ready, draftPersisted, sourceCopy, sessionDirty, busyExport;
    private boolean processRecoveryLoss;
    private volatile boolean dead, exportAborted;
    private volatile boolean exportWriteCompleted;
    private volatile AssetFileDescriptor activeInputDescriptor, activeOutputDescriptor;
    private volatile InputStream activeInput;
    private volatile OutputStream activeOutput;

    public static Intent create(Context context, String extension) {
        String normalized = normalizeExtension(extension);
        return baseIntent(context)
                .putExtra(EXTRA_MODE, MODE_CREATE)
                .putExtra(EXTRA_EXTENSION, normalized);
    }

    public static Intent edit(Context context, Uri source, String mime, String name) {
        if (source == null || !"content".equalsIgnoreCase(source.getScheme())
                || source.getAuthority() == null || source.getAuthority().isEmpty()) {
            throw new IllegalArgumentException("文本编辑仅接受 content URI");
        }
        String type = cleanMime(mime, null);
        Intent intent = baseIntent(context)
                .putExtra(EXTRA_MODE, MODE_EDIT)
                .putExtra(EXTRA_NAME, name == null ? null : safeName(name, ""))
                .putExtra(EXTRA_MIME, type);
        if (type == null) intent.setData(source);
        else intent.setDataAndType(source, type);
        intent.setClipData(ClipData.newRawUri("只读文本来源", source));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    public static Intent resume(Context context, String draftId) {
        if (!validDraftId(draftId)) throw new IllegalArgumentException("草稿标识无效");
        return baseIntent(context)
                .putExtra(EXTRA_MODE, MODE_RESUME)
                .putExtra(EXTRA_DRAFT_ID, draftId);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildUi();
        RetainedDraft retained = lastNonConfigurationSnapshot();
        if (retained != null) {
            restoreEditorSession(retained);
            return;
        }
        String restoredDraft = saved == null ? null : saved.getString(STATE_DRAFT_ID);
        boolean pendingSnapshotLost = saved != null
                && "1".equals(saved.getString(STATE_PENDING_SNAPSHOT));
        if (validDraftId(restoredDraft)) {
            sourceUri = saved.getParcelable(STATE_SOURCE_URI);
            if (sourceUri == null) sourceUri = getIntent().getData();
            processRecoveryLoss = pendingSnapshotLost;
            initializeResume(restoredDraft);
            return;
        }
        if (pendingSnapshotLost) {
            initializationFailed("检测到未持久化的最新草稿，但系统已结束原进程，内存快照无法恢复。请重新打开来源文件；磁盘上的旧草稿未被覆盖。");
            return;
        }
        Intent intent = getIntent();
        String mode = intent.getStringExtra(EXTRA_MODE);
        if (MODE_CREATE.equals(mode) || mode == null) {
            initializeCreate(intent.getStringExtra(EXTRA_EXTENSION));
        } else if (MODE_EDIT.equals(mode)) {
            Uri source = intent.getData();
            if (source == null) {
                initializationFailed("没有收到可读取的来源文件。");
            } else {
                initializeSource(
                        source,
                        intent.getStringExtra(EXTRA_MIME),
                        intent.getStringExtra(EXTRA_NAME));
            }
        } else if (MODE_RESUME.equals(mode)) {
            String id = intent.getStringExtra(EXTRA_DRAFT_ID);
            if (validDraftId(id)) initializeResume(id);
            else initializationFailed("草稿标识无效。");
        } else {
            initializationFailed("无法识别编辑器启动方式。");
        }
    }

    private static Intent baseIntent(Context context) {
        Intent intent = new Intent(context, TextEditorActivity.class);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private void buildUi() {
        ToolUi.window(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = new LinearLayout(this);
        editorRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ToolUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int bottom = bars.bottom;
                if (insets.isVisible(WindowInsets.Type.ime())) {
                    bottom = Math.max(bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                }
                view.setPadding(bars.left, bars.top, bars.right, bottom);
                scheduleEditorLayout();
                return insets;
            });
        }
        ViewerButtons.header(this, root, "文本编辑器");
        View toolbar = root.getChildAt(0);
        if (toolbar instanceof LinearLayout) {
            LinearLayout toolbarRow = (LinearLayout) toolbar;
            for (int index = 0; index < toolbarRow.getChildCount(); index++) {
                View child = toolbarRow.getChildAt(index);
                if (child instanceof TextView) { toolbarTitle = (TextView) child; break; }
            }
            if (toolbarTitle != null) {
                toolbarTitle.setMinHeight(ToolUi.dp(this, 48));
                toolbarTitle.setGravity(Gravity.CENTER_VERTICAL);
                toolbarTitle.setFocusable(true);
                toolbarTitle.setOnClickListener(v -> showDocumentInfo());
                toolbarTitle.setContentDescription("文本编辑器，查看文件信息和完整状态");
                toolbarTitle.setTooltipText("查看文件信息和完整状态");
                toolbarTitle.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setClassName(android.widget.Button.class.getName());
                    }
                });
            }
            headerSave = ToolUi.headerAction(this, "另存", this::requestSaveCopy);
            ((LinearLayout) toolbar).addView(headerSave,
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.MATCH_PARENT));
        }

        LinearLayout body = new LinearLayout(this);
        editorBody = body;
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ToolUi.dp(this, 16), ToolUi.dp(this, 6),
                ToolUi.dp(this, 16), ToolUi.dp(this, 6));
        bodyViewport = new ScrollView(this);
        bodyViewport.setFillViewport(true);
        bodyViewport.setClipToPadding(false);
        bodyViewport.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(bodyViewport, new LinearLayout.LayoutParams(-1, 0, 1f));

        title = ToolUi.text(this, "正在准备编辑器…", 17);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { updateToolbarTitle(); }
            @Override public void afterTextChanged(Editable value) { }
        });
        ToolUi.add(this, body, title, 0);
        metadata = ToolUi.subtitle(this, "本机草稿");
        metadata.setMaxLines(1);
        metadata.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ToolUi.add(this, body, metadata, 2);
        counter = ToolUi.subtitle(this, characterText(0));
        counter.setMaxLines(1);
        ToolUi.add(this, body, counter, 0);
        status = ToolUi.status(this, "正在准备文本草稿…");
        setStatus(status.getText(), ViewerButtons.Tone.NEUTRAL);
        // Complete status text remains visible through scrolling even when a long error
        // would otherwise squeeze the editor or be silently ellipsized.
        status.setMaxLines(Integer.MAX_VALUE);
        status.setEllipsize(null);
        status.setTextIsSelectable(true);
        statusViewport = new ScrollView(this);
        statusViewport.setFillViewport(false);
        statusViewport.setVerticalScrollBarEnabled(true);
        statusViewport.addView(status, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, ToolUi.dp(this, 72));
        statusParams.topMargin = ToolUi.dp(this, 6);
        body.addView(statusViewport, statusParams);

        editor = ToolUi.input(this, "输入文本内容");
        editor.setTextSize(15);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinHeight(ToolUi.dp(this, 128));
        editor.setHorizontallyScrolling(false);
        editor.setVerticalScrollBarEnabled(true);
        editor.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // Keep the native editor, save actions and error state available in landscape.
        // NO_EXTRACT_UI alone can retain an IME-owned fullscreen window over the app.
        editor.setImeOptions(editor.getImeOptions() | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        editor.setFilters(new InputFilter[]{new EditorLengthFilter()});
        // Large editable text must not enter the Activity state Bundle.
        editor.setSaveEnabled(false);
        editor.setEnabled(false);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                refreshCount();
                if (!settingText && ready && !busyExport) {
                    sessionDirty = true;
                    invalidateSavedCopy();
                    scheduleAutoSave();
                }
            }
        });
        LinearLayout.LayoutParams editorParams =
                new LinearLayout.LayoutParams(-1, ToolUi.dp(this, 160));
        editorParams.topMargin = ToolUi.dp(this, 6);
        body.addView(editor, editorParams);

        LinearLayout actions = new LinearLayout(this);
        editorActions = actions;
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setBackgroundColor(ToolUi.SURFACE);
        actions.setPadding(ToolUi.dp(this, 16), ToolUi.dp(this, 4),
                ToolUi.dp(this, 16), ToolUi.dp(this, 10));
        saveButton = ViewerButtons.action(this, "另存副本", true, R.drawable.viewer_m3_save, this::requestSaveCopy);
        viewButton = ViewerButtons.action(this, "查看", false, R.drawable.viewer_m3_visibility, this::viewSavedCopy);
        viewButton.setVisibility(View.GONE);

        boolean stackActions = shouldStackActions();
        actionRow = new LinearLayout(this);
        // Buttons are centered controls, not a text baseline row. A vertical first measure
        // need not initialize LinearLayout's horizontal baseline arrays.
        actionRow.setBaselineAligned(false);
        actionRow.setOrientation(stackActions ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (stackActions) {
            actionRow.addView(saveButton, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams viewParams = new LinearLayout.LayoutParams(-1, -2);
            viewParams.topMargin = ToolUi.dp(this, 8);
            actionRow.addView(viewButton, viewParams);
        } else {
            LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, -2, 1f);
            LinearLayout.LayoutParams viewParams = new LinearLayout.LayoutParams(0, -2, 1f);
            viewParams.leftMargin = ToolUi.dp(this, 8);
            actionRow.addView(saveButton, saveParams);
            actionRow.addView(viewButton, viewParams);
        }
        actions.addView(actionRow, new LinearLayout.LayoutParams(-1, -2));
        root.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        root.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> scheduleEditorLayout());
        bodyViewport.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> scheduleEditorLayout());
        body.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> scheduleEditorLayout());
        root.getViewTreeObserver().addOnGlobalFocusChangeListener(resizeFocusListener);
        setContentView(root);
        scheduleEditorLayout();
        controls(false);
    }

    private boolean shouldStackActions() {
        int width = getResources().getConfiguration().screenWidthDp;
        return width < 400 || (width < 600 && getResources().getConfiguration().fontScale >= 1.3f);
    }

    private void updateToolbarTitle() {
        if (toolbarTitle == null || title == null) return;
        toolbarTitle.setText(compactLayout ? title.getText() : "文本编辑器");
        toolbarTitle.setContentDescription((compactLayout ? title.getText() : "文本编辑器") + "，查看文件信息和完整状态");
    }

    private void showDocumentInfo() {
        abandonResizeFocusRestore();
        if (title == null || status == null) return;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("文件信息与状态")
                .setMessage(title.getText() + "\n" + metadata.getText() + "\n" + counter.getText()
                        + "\n\n" + status.getText())
                .setPositiveButton("返回编辑", null);
        if (lastSavedUri != null && editorActions.getVisibility() != View.VISIBLE) {
            dialog.setNeutralButton("查看已保存副本", (d, w) -> viewSavedCopy());
        }
        dialog.show();
    }

    private void scheduleEditorLayout() {
        if (dead || editorRoot == null || editorLayoutQueued) return;
        editorLayoutQueued = true;
        if (!handler.post(updateEditorLayout)) editorLayoutQueued = false;
    }

    private void onEditorFocusChanged(View oldFocus, View newFocus) {
        if (newFocus != null) {
            // Explicit keyboard/accessibility focus always wins over an old editing intent.
            editorFocusIntent = newFocus == editor;
            cancelResizeFocusRestore();
        } else if (oldFocus == editor && editorFocusIntent && !dead && editor.isEnabled() && hasWindowFocus()
                && editorRoot.isInLayout() && hasVisibleIme()) {
            // API35 may briefly apply the previous orientation's IME height. A zero-sized
            // ancestor then clears descendant focus in View.sizeChange. Remember only this
            // layout-induced editor -> null transition, never ordinary user navigation.
            restoreResizeFocus = true;
            resizeFocusDeadline = SystemClock.uptimeMillis() + 1500;
            resizeSelectionStart = editor.getSelectionStart();
            resizeSelectionEnd = editor.getSelectionEnd();
            resizeFocusGeometry.setEmpty();
            editorRoot.removeCallbacks(restoreEditorFocus);
            editorRoot.postOnAnimation(restoreEditorFocus);
        }
    }

    private boolean hasVisibleIme() {
        if (Build.VERSION.SDK_INT < 30 || editorRoot == null) return false;
        WindowInsets insets = editorRoot.getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime())
                && insets.getInsets(WindowInsets.Type.ime()).bottom > 0;
    }

    private void restoreFocusAfterImeResize() {
        if (!restoreResizeFocus) return;
        if (dead || isFinishing() || isDestroyed() || !hasWindowFocus() || !editor.isEnabled()
                || getCurrentFocus() != null || !hasVisibleIme() || SystemClock.uptimeMillis() > resizeFocusDeadline) {
            cancelResizeFocusRestore();
            return;
        }
        Rect visible = new Rect(), viewport = new Rect(), frame = new Rect();
        editorRoot.getWindowVisibleDisplayFrame(frame);
        boolean settled = !editorRoot.isInLayout() && !editorRoot.isLayoutRequested()
                && !bodyViewport.isLayoutRequested() && !editor.isLayoutRequested()
                && editor.getGlobalVisibleRect(visible) && bodyViewport.getGlobalVisibleRect(viewport);
        // getGlobalVisibleRect uses root coordinates; visibleDisplayFrame is on screen.
        int[] location = new int[2]; editorRoot.getRootView().getLocationOnScreen(location);
        visible.offset(location[0], location[1]); viewport.offset(location[0], location[1]);
        settled = settled && visible.intersect(viewport) && visible.intersect(frame)
                && visible.height() >= editor.getLineHeight() + editor.getCompoundPaddingTop() + editor.getCompoundPaddingBottom();
        if (settled && visible.equals(resizeFocusGeometry)) {
            int start = resizeSelectionStart, end = resizeSelectionEnd;
            cancelResizeFocusRestore();
            // Two consecutive animation frames with a real visible text line, outside layout.
            // No forced IME show or text mutation, and no pending action may take focus away.
            if (editor.requestFocus() && start >= 0 && end >= 0)
                editor.setSelection(Math.min(start, editor.length()), Math.min(end, editor.length()));
            return;
        }
        if (settled) resizeFocusGeometry.set(visible); else resizeFocusGeometry.setEmpty();
        editorRoot.postOnAnimation(restoreEditorFocus);
    }

    private void cancelResizeFocusRestore() {
        restoreResizeFocus = false;
        resizeFocusGeometry.setEmpty();
        if (editorRoot != null) editorRoot.removeCallbacks(restoreEditorFocus);
    }

    private void abandonResizeFocusRestore() {
        editorFocusIntent = false;
        cancelResizeFocusRestore();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Rect bounds = new Rect();
            if (editor == null || !editor.getGlobalVisibleRect(bounds)) abandonResizeFocusRestore();
            else {
                int[] location = new int[2]; editor.getRootView().getLocationOnScreen(location);
                bounds.offset(location[0], location[1]);
                if (!bounds.contains((int) event.getRawX(), (int) event.getRawY())) abandonResizeFocusRestore();
                else editorFocusIntent = true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus) abandonResizeFocusRestore();
        super.onWindowFocusChanged(hasFocus);
    }

    private void fitEditorLayout() {
        if (editorRoot == null || editorRoot.getWidth() == 0 || editor == null || actionRow == null) return;
        float density = getResources().getDisplayMetrics().density;
        int height = editorRoot.getHeight() - editorRoot.getPaddingTop() - editorRoot.getPaddingBottom();
        int width = editorRoot.getWidth() - editorRoot.getPaddingLeft() - editorRoot.getPaddingRight();
        boolean compact = height / density < 480;
        int actionsVisibility = height / density < 280 ? View.GONE : View.VISIBLE;
        if (editorActions.getVisibility() != actionsVisibility) editorActions.setVisibility(actionsVisibility);
        if (compactLayout != compact) {
            compactLayout = compact;
            title.setVisibility(compact ? View.GONE : View.VISIBLE);
            metadata.setVisibility(compact ? View.GONE : View.VISIBLE);
            counter.setVisibility(compact ? View.GONE : View.VISIBLE);
            updateToolbarTitle();
        }
        // On wide/short windows two short actions fit even with 1.5 fontScale.
        // Tall narrow screens retain stacked controls. No reduced font or touch target.
        boolean stack = width / density < 320 || (!compact && shouldStackActions());
        int orientation = stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
        if (actionRow.getOrientation() != orientation) {
            actionRow.setOrientation(orientation);
            saveButton.setLayoutParams(stack ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams viewParams = stack ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f);
            if (stack) viewParams.topMargin = ToolUi.dp(this, 8); else viewParams.leftMargin = ToolUi.dp(this, 8);
            viewButton.setLayoutParams(viewParams);
        }
        int bodyPad = ToolUi.dp(this, compact ? 4 : 6);
        if (editorBody.getPaddingTop() != bodyPad) editorBody.setPadding(ToolUi.dp(this, 16), bodyPad, ToolUi.dp(this, 16), bodyPad);
        int bottomPad = ToolUi.dp(this, compact ? 6 : 10);
        if (editorActions.getPaddingBottom() != bottomPad) editorActions.setPadding(ToolUi.dp(this, 16), ToolUi.dp(this, 4), ToolUi.dp(this, 16), bottomPad);
        int statusPad = ToolUi.dp(this, compact ? 4 : 10);
        if (status.getPaddingTop() != statusPad) status.setPadding(ToolUi.dp(this, 12), statusPad, ToolUi.dp(this, 12), statusPad);
        LinearLayout.LayoutParams statusParams = (LinearLayout.LayoutParams) statusViewport.getLayoutParams();
        int statusHeight = ToolUi.dp(this, compact ? 56 : 72);
        int gap = ToolUi.dp(this, compact ? 4 : 6);
        if (statusParams.height != statusHeight || statusParams.topMargin != gap) {
            statusParams.height = statusHeight; statusParams.topMargin = gap; statusViewport.setLayoutParams(statusParams);
        }
        if (bodyViewport.getHeight() == 0) return;
        int chrome = editorBody.getPaddingTop() + editorBody.getPaddingBottom();
        for (int i = 0; i < editorBody.getChildCount(); i++) {
            View child = editorBody.getChildAt(i);
            if (child == editor || child.getVisibility() == View.GONE) continue;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) child.getLayoutParams();
            chrome += (child == statusViewport ? statusHeight : child.getMeasuredHeight()) + params.topMargin + params.bottomMargin;
        }
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) editor.getLayoutParams();
        int desired = Math.max(ToolUi.dp(this, 128), bodyViewport.getHeight() - chrome - gap);
        if (params.height != desired || params.topMargin != gap) { params.height = desired; params.topMargin = gap; editor.setLayoutParams(params); }
    }

    private void initializeCreate(String requestedExtension) {
        try {
            extension = normalizeExtension(requestedExtension);
            name = "未命名." + extension;
            mime = mimeForExtension(extension, "text/plain");
            draftId = UUID.randomUUID().toString();
            String content = templateForExtension(extension);
            applyDraft(new TextDraftStore.Draft(
                    draftId, name, extension, mime, content, false, 0L), false);
            setStatus("已载入模板。");
            if (!saveDraftNow(false)) {
                showDraftFailure("新草稿尚未写入本机，请检查可用空间后再继续编辑。");
            }
        } catch (IllegalArgumentException error) {
            initializationFailed(error.getMessage());
        }
    }

    private void initializeSource(Uri source, String suppliedMime, String suppliedName) {
        sourceUri = source;
        draftId = UUID.randomUUID().toString();
        title.setText("正在载入文件…");
        metadata.setText("来源只读");
        setStatus("正在读取文本…");
        controls(true);
        int token = ++generation;
        loadFuture = io.submit(() -> {
            try {
                LoadedText loaded = readSource(source, suppliedMime, suppliedName);
                runOnUiThread(() -> {
                    if (dead || token != generation) return;
                    mime = loaded.mime;
                    extension = loaded.extension;
                    name = loaded.name;
                    applyDraft(new TextDraftStore.Draft(
                            draftId,
                            name,
                            extension,
                            mime,
                            loaded.content,
                            true,
                            System.currentTimeMillis()), false);
                    setStatus("已载入来源副本（" + loaded.encoding + "）。");
                    if (!saveDraftNow(false)) {
                        showDraftFailure("来源副本尚未写入本机，请检查可用空间后再继续编辑。");
                    }
                });
            } catch (Exception | OutOfMemoryError error) {
                String message = sourceError(error);
                runOnUiThread(() -> {
                    if (!dead && token == generation) initializationFailed(message);
                });
            }
        });
    }

    private void initializeResume(String id) {
        draftId = id;
        title.setText("正在恢复草稿…");
        metadata.setText("本机草稿");
        setStatus("正在读取本机草稿…");
        controls(true);
        int token = ++generation;
        loadFuture = io.submit(() -> {
            try {
                TextDraftStore.Draft draft = TextDraftStore.load(this, id);
                runOnUiThread(() -> {
                    if (dead || token != generation) return;
                    applyDraft(draft, true);
                    setStatus("已恢复本机草稿。", ViewerButtons.Tone.SUCCESS);
                    if (processRecoveryLoss) {
                        processRecoveryLoss = false;
                        setStatus("仅恢复上次成功保存的版本：最新修改未能落盘，原进程的内存快照已丢失。", ViewerButtons.Tone.WARNING);
                        new AlertDialog.Builder(this).setTitle("恢复的是上次保存版本")
                                .setMessage("上次草稿写入失败后进程已结束，最新未保存内容无法恢复。当前仅显示磁盘上的旧版本，未将其当作最新内容。")
                                .setPositiveButton("知道了", null).show();
                    }
                });
            } catch (Exception | OutOfMemoryError error) {
                String message = "草稿恢复失败：" + safeError(error);
                runOnUiThread(() -> {
                    if (!dead && token == generation) initializationFailed(message);
                });
            }
        });
    }

    private void applyDraft(TextDraftStore.Draft draft, boolean persisted) {
        draftId = draft.id;
        name = draft.name;
        extension = draft.extension;
        mime = draft.mime;
        sourceCopy = draft.sourceCopy;
        settingText = true;
        try {
            editor.setText(draft.content);
            editor.setSelection(0);
        } finally {
            settingText = false;
        }
        ready = true;
        draftPersisted = persisted;
        lastDraftSavedAt = persisted ? draft.updatedAt : 0L;
        sessionRevision = lastDraftSavedAt;
        sessionDirty = !persisted;
        lastSavedUri = null;
        lastSavedMime = null;
        viewButton.setVisibility(View.GONE);
        title.setText(name);
        metadata.setText(extension.toUpperCase(Locale.ROOT)
                + (draft.sourceCopy ? " · 来源只读" : " · 本机草稿"));
        editor.setHint("输入 " + extension.toUpperCase(Locale.ROOT) + " 文本");
        refreshCount();
        controls(false);
    }

    private void refreshCount() {
        if (counter != null) counter.setText(characterText(editor.getText().length()));
    }

    private void setStatus(CharSequence message) {
        setStatus(message, ViewerButtons.Tone.NEUTRAL);
    }

    private void setStatus(CharSequence message, ViewerButtons.Tone tone) {
        ViewerButtons.status(status, message, tone);
    }

    private void scheduleAutoSave() {
        handler.removeCallbacks(autoSave);
        if (ready && !busyExport && !dead) {
            setStatus("等待自动保存草稿…", ViewerButtons.Tone.WARNING);
            handler.postDelayed(autoSave, AUTOSAVE_DELAY_MS);
        }
    }

    private boolean saveDraftNow(boolean userVisible) {
        handler.removeCallbacks(autoSave);
        if (!ready || draftId == null || dead) return false;
        // onBackPressed, onPause and state saving may all run for the same revision.
        // Rewriting an untouched draft also creates false conflicts in a second editor.
        if (draftPersisted && !sessionDirty && sessionRevision > 0) return true;
        String content = editor.getText().toString();
        if (content.length() > MAX_CHARS) {
            reportDraftFailure("草稿超过 20 万字符上限。", true);
            return false;
        }
        try {
            long savedAt = TextDraftStore.save(this, new TextDraftStore.Draft(
                    draftId, name, extension, mime, content, sourceCopy, 0L), sessionRevision);
            draftPersisted = true;
            lastDraftSavedAt = savedAt; sessionRevision = savedAt; sessionDirty = false;
            setStatus("草稿已保存到本机 · " + formatTime(savedAt), ViewerButtons.Tone.SUCCESS);
            return true;
        } catch (TextDraftStore.ConflictException conflict) {
            // Keep the other editor's committed document. This editor becomes an independent
            // draft even if saving the conflict copy itself fails (retained below on rotation).
            draftId = UUID.randomUUID().toString();
            name = safeName("冲突副本-" + name, "冲突副本." + extension);
            sessionRevision = 0L; lastDraftSavedAt = 0L; draftPersisted = false; sessionDirty = true;
            if (title != null) title.setText(name);
            try {
                long savedAt = TextDraftStore.save(this, new TextDraftStore.Draft(
                        draftId, name, extension, mime, content, sourceCopy, 0L), 0L);
                draftPersisted = true; lastDraftSavedAt = savedAt; sessionRevision = savedAt; sessionDirty = false;
                setStatus("发现其他编辑已更新原草稿。双方内容已保留，当前内容保存为独立冲突副本。", ViewerButtons.Tone.WARNING);
                if (!dead && !isFinishing()) new AlertDialog.Builder(this).setTitle("已保留冲突副本")
                        .setMessage("原草稿保留另一编辑的修改；当前输入已另存为“" + name + "”，可在工作台分别打开。")
                        .setPositiveButton("知道了", null).show();
                return true;
            } catch (IOException | RuntimeException failedCopy) {
                reportDraftFailure("原草稿已被其他编辑更新，未覆盖。冲突副本暂未保存，当前最新内容仍保留在编辑页：" + safeError(failedCopy), userVisible);
                return false;
            }
        } catch (IOException | RuntimeException error) {
            sessionDirty = true;
            reportDraftFailure("草稿保存失败：" + safeError(error), userVisible);
            return false;
        }
    }

    private void reportDraftFailure(String message, boolean forceDialog) {
        setStatus(message, ViewerButtons.Tone.ERROR);
        long now = System.currentTimeMillis();
        if (forceDialog || now - lastDraftFailureAt > 30_000L) {
            lastDraftFailureAt = now;
            showDraftFailure(message);
        }
    }

    private void showDraftFailure(String message) {
        if (!dead && !isFinishing()) {
            new AlertDialog.Builder(this)
                    .setTitle("本机草稿未保存")
                    .setMessage(message + "\n\n来源文件不会被修改。请保留当前页面并检查可用空间。")
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    private void requestSaveCopy() {
        abandonResizeFocusRestore();
        if (!ready || busyExport) return;
        if (!saveDraftNow(true)) return;
        String type = mimeForExtension(extension, mime);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_TITLE, ensureExtension(name, extension))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_CREATE_DOCUMENT);
        } catch (ActivityNotFoundException | SecurityException error) {
            setStatus("系统没有可用的另存位置选择器。", ViewerButtons.Tone.ERROR);
            ToolUi.error(this, "系统没有可用的另存位置选择器。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_CREATE_DOCUMENT) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            setStatus("已取消另存；来源文件、草稿和已有副本均未删除。");
            return;
        }
        Uri destination = data.getData();
        if (!"content".equalsIgnoreCase(destination.getScheme())
                || (sourceUri != null && sourceUri.equals(destination))) {
            setStatus("另存目标无效，未写入任何内容。", ViewerButtons.Tone.ERROR);
            ToolUi.error(this, "另存目标无效，未写入任何内容。");
            return;
        }
        if (!ready) {
            setStatus("草稿尚未恢复，本次未写入；正在尝试清理刚创建的空目标。", ViewerButtons.Tone.WARNING);
            io.execute(() -> deleteIncomplete(destination));
            return;
        }
        beginExport(destination);
    }

    private void beginExport(Uri destination) {
        String content = editor.getText().toString();
        String exportMime = mimeForExtension(extension, mime);
        synchronized (exportLock) {
            pendingSaveUri = destination;
            exportWriteCompleted = false;
            exportAborted = false;
        }
        busyExport = true;
        controls(true);
        setStatus("正在以 UTF-8 写入新副本…");
        int token = generation;
        exportFuture = io.submit(() -> {
            ExportResult result;
            try {
                writeUtf8(destination, content);
                synchronized (exportLock) {
                    if (exportAborted || dead) throw new IOException("保存已取消。");
                    exportWriteCompleted = true;
                }
                result = new ExportResult(true, false, "");
            } catch (Exception | OutOfMemoryError error) {
                boolean deleted = deleteIncomplete(destination);
                result = new ExportResult(false, deleted, safeError(error));
            }
            ExportResult completed = result;
            runOnUiThread(() -> finishExport(token, destination, exportMime, completed));
        });
    }

    private void writeUtf8(Uri destination, String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > TextDraftStore.MAX_CONTENT_BYTES) {
            throw new IOException("副本超过 2 MiB 的 UTF-8 写入上限。");
        }
        if (dead || exportAborted || Thread.currentThread().isInterrupted()) {
            throw new IOException("保存已取消。");
        }
        AssetFileDescriptor descriptor = getContentResolver()
                .openAssetFileDescriptor(destination, "wt", exportSignal);
        if (descriptor == null) throw new IOException("目标位置没有返回可写文件。");
        activeOutputDescriptor = descriptor;
        try (AssetFileDescriptor closeDescriptor = descriptor;
             OutputStream stream = closeDescriptor.createOutputStream()) {
            activeOutput = stream;
            int offset = 0;
            while (offset < bytes.length) {
                if (Thread.currentThread().isInterrupted() || exportSignal.isCanceled()
                        || dead || exportAborted) {
                    throw new IOException("保存已取消。");
                }
                int count = Math.min(8192, bytes.length - offset);
                stream.write(bytes, offset, count);
                offset += count;
            }
            stream.flush();
        } finally {
            activeOutput = null;
            activeOutputDescriptor = null;
        }
    }

    private boolean deleteIncomplete(Uri destination) {
        if (sourceUri != null && sourceUri.equals(destination)) return false;
        try {
            return DocumentsContract.isDocumentUri(this, destination)
                    && DocumentsContract.deleteDocument(getContentResolver(), destination);
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private void finishExport(int token, Uri destination, String exportMime, ExportResult result) {
        if (dead || token != generation) return;
        synchronized (exportLock) {
            if (dead || token != generation) return;
            if (pendingSaveUri != null && pendingSaveUri.equals(destination)) pendingSaveUri = null;
            exportWriteCompleted = false;
            exportAborted = false;
        }
        busyExport = false;
        controls(false);
        if (result.success) {
            lastSavedUri = destination;
            lastSavedMime = exportMime;
            viewButton.setVisibility(View.VISIBLE);
            // controls() above saw the previous (possibly null) saved URI. Refresh after
            // publishing the new copy so the newly visible View action is usable now.
            controls(false);
            setStatus("UTF-8 副本已保存；本机草稿仍保留。", ViewerButtons.Tone.SUCCESS);
            setResult(RESULT_OK, new Intent().setDataAndType(destination, exportMime));
            new AlertDialog.Builder(this)
                    .setTitle("保存成功")
                    .setMessage("已写入 UTF-8 副本，来源文件和本机草稿保持不变。")
                    .setNegativeButton("完成", null)
                    .setPositiveButton("查看", (dialog, which) -> viewSavedCopy())
                    .show();
        } else {
            String cleanup = result.deleted
                    ? "本次新创建的不完整文件已删除。"
                    : "无法确认不完整文件是否删除，请在目标位置手动检查；来源文件未被修改。";
            setStatus("另存失败：" + result.message + " " + cleanup, ViewerButtons.Tone.ERROR);
            new AlertDialog.Builder(this)
                    .setTitle("另存失败")
                    .setMessage(result.message + "\n\n" + cleanup)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    private void viewSavedCopy() {
        abandonResizeFocusRestore();
        if (lastSavedUri == null) {
            setStatus("请先成功另存一份副本。", ViewerButtons.Tone.WARNING);
            return;
        }
        try {
            ViewerEntry.open(this, lastSavedUri, lastSavedMime);
        } catch (RuntimeException error) {
            setStatus("无法打开已保存副本，请从文件管理器重新打开。", ViewerButtons.Tone.ERROR);
            ToolUi.error(this, "无法打开已保存副本，请从文件管理器重新打开。");
        }
    }

    private void invalidateSavedCopy() {
        if (lastSavedUri != null) {
            lastSavedUri = null;
            lastSavedMime = null;
            viewButton.setVisibility(View.GONE);
        }
    }

    private void controls(boolean busy) {
        boolean usable = ready && !busy && !busyExport && !dead;
        if (editor != null) editor.setEnabled(usable);
        if (headerSave != null) headerSave.setEnabled(usable);
        if (saveButton != null) saveButton.setEnabled(usable);
        if (viewButton != null) viewButton.setEnabled(lastSavedUri != null && !busyExport);
    }

    private void initializationFailed(String message) {
        ready = false;
        editor.setEnabled(false);
        saveButton.setEnabled(false);
        title.setText("无法打开文本");
        metadata.setText("来源或草稿不可用");
        setStatus(message, ViewerButtons.Tone.ERROR);
        if (!dead) {
            new AlertDialog.Builder(this)
                    .setTitle("无法打开文本")
                    .setMessage(message)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    @Override public void onBackPressed() {
        abandonResizeFocusRestore();
        if (busyExport) {
            new AlertDialog.Builder(this)
                    .setTitle("正在保存副本")
                    .setMessage("请等待当前保存结束，避免留下不完整文件。")
                    .setPositiveButton("继续等待", null)
                    .show();
            return;
        }
        if (!ready || saveDraftNow(false)) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("草稿尚未保存")
                .setMessage("本机草稿写入失败。继续编辑可重试，或仍然离开。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("仍然离开", (dialog, which) -> leaveAfterDraftFailure())
                .show();
    }

    private void leaveAfterDraftFailure() {
        super.onBackPressed();
    }

    @Override protected void onPause() {
        abandonResizeFocusRestore();
        handler.removeCallbacks(autoSave);
        super.onPause();
        if (ready && !saveDraftNow(false)) {
            Toast.makeText(this, "本机草稿保存失败，请返回页面检查可用空间。", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        boolean saved = ready && saveDraftNow(false);
        if (ready && draftPersisted && validDraftId(draftId)) {
            state.putString(STATE_DRAFT_ID, draftId);
        }
        if (ready && (!saved || sessionDirty)) state.putString(STATE_PENDING_SNAPSHOT, "1");
        if (sourceUri != null) state.putParcelable(STATE_SOURCE_URI, sourceUri);
        super.onSaveInstanceState(state);
    }

    /** One bounded immutable snapshot per Activity; no static map and no body in Binder Bundle. */
    @Override public Object onRetainNonConfigurationInstance() {
        if (!ready || editor == null || !validDraftId(draftId)) return null;
        String content = editor.getText().toString();
        if (content.length() > MAX_CHARS) return null;
        return new RetainedDraft(new TextDraftStore.Draft(draftId, name, extension, mime,
                content, sourceCopy, sessionRevision), sourceUri, draftPersisted,
                sessionDirty, editor.getSelectionStart());
    }

    private RetainedDraft lastNonConfigurationSnapshot() {
        Object retained = getLastNonConfigurationInstance();
        return retained instanceof RetainedDraft ? (RetainedDraft) retained : null;
    }

    private void restoreEditorSession(RetainedDraft retained) {
        sourceUri = retained.source;
        applyDraft(retained.draft, retained.persisted);
        sessionRevision = retained.draft.updatedAt;
        sessionDirty = retained.dirty;
        editor.setSelection(Math.max(0, Math.min(retained.selection, editor.getText().length())));
        setStatus(retained.dirty ? "已恢复最新内存快照；此前写入失败的内容仍在，请保留页面并重试保存。" : "已恢复编辑会话。",
                retained.dirty ? ViewerButtons.Tone.WARNING : ViewerButtons.Tone.SUCCESS);
        if (retained.dirty) handler.postDelayed(autoSave, AUTOSAVE_DELAY_MS);
    }

    private static final class RetainedDraft {
        final TextDraftStore.Draft draft;
        final Uri source;
        final boolean persisted, dirty;
        final int selection;
        RetainedDraft(TextDraftStore.Draft draft, Uri source, boolean persisted, boolean dirty, int selection) {
            this.draft = draft; this.source = source; this.persisted = persisted; this.dirty = dirty; this.selection = selection;
        }
    }

    @Override protected void onDestroy() {
        dead = true;
        cancelResizeFocusRestore();
        if (editorRoot != null && editorRoot.getViewTreeObserver().isAlive())
            editorRoot.getViewTreeObserver().removeOnGlobalFocusChangeListener(resizeFocusListener);
        generation++;
        handler.removeCallbacksAndMessages(null);
        if (loadFuture != null) loadFuture.cancel(true);
        if (exportFuture != null) exportFuture.cancel(true);
        Uri incomplete;
        synchronized (exportLock) {
            exportAborted = true;
            incomplete = busyExport && !exportWriteCompleted ? pendingSaveUri : null;
        }
        startBackgroundCleanup(incomplete);
        super.onDestroy();
    }

    private void startBackgroundCleanup(Uri incomplete) {
        Thread cleanup = new Thread(() -> {
            closeQuietly(activeOutput);
            closeQuietly(activeOutputDescriptor);
            closeQuietly(activeInput);
            closeQuietly(activeInputDescriptor);
            try { loadSignal.cancel(); } catch (RuntimeException ignored) { }
            try { exportSignal.cancel(); } catch (RuntimeException ignored) { }
            if (incomplete != null) {
                try {
                    io.execute(() -> deleteIncomplete(incomplete));
                } catch (RejectedExecutionException ignored) {
                    deleteIncomplete(incomplete);
                }
            }
            io.shutdown();
        }, "text-editor-cleanup");
        cleanup.setDaemon(true);
        cleanup.start();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try { closeable.close(); } catch (Exception ignored) { }
    }

    private LoadedText readSource(Uri uri, String suppliedMime, String suppliedName)
            throws IOException {
        ContentResolver resolver = getContentResolver();
        String providerName = null;
        long providerSize = -1L;
        try (Cursor cursor = resolver.query(
                uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null, loadSignal)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameColumn >= 0 && !cursor.isNull(nameColumn)) {
                    providerName = cursor.getString(nameColumn);
                }
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
                    providerSize = cursor.getLong(sizeColumn);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Not every provider exposes OpenableColumns.
        }
        if (providerSize > MAX_SOURCE_BYTES) {
            throw new SourceLimitException("来源文件超过 1 MiB 的只读编辑上限。");
        }
        String providerMime = resolver.getType(uri);
        String chosenMime = cleanMime(
                !isBlank(suppliedMime) ? suppliedMime : providerMime, "text/plain");
        String chosenName = safeName(
                !isBlank(suppliedName) ? suppliedName : providerName, "只读文本");
        String chosenExtension = extensionFromName(chosenName);
        if (chosenExtension.isEmpty()) chosenExtension = extensionFromMime(chosenMime);
        if (chosenExtension.isEmpty()) chosenExtension = "txt";
        chosenName = ensureExtension(chosenName, chosenExtension);
        chosenMime = mimeForExtension(chosenExtension, chosenMime);

        AssetFileDescriptor descriptor =
                resolver.openAssetFileDescriptor(uri, "r", loadSignal);
        if (descriptor == null) throw new IOException("来源应用没有返回可读文件。");
        activeInputDescriptor = descriptor;
        try {
            InputStream raw = descriptor.createInputStream();
            activeInput = raw;
            try (InputStream closeRaw = raw;
                 InputStream limited = new LimitedInputStream(closeRaw, MAX_SOURCE_BYTES);
                 TextPager pager = new TextPager(limited)) {
                StringBuilder content = new StringBuilder();
                while (true) {
                    if (Thread.currentThread().isInterrupted() || loadSignal.isCanceled()) {
                        throw new IOException("读取已取消。");
                    }
                    String page = pager.next();
                    if ((long) content.length() + page.length() > MAX_CHARS) {
                        throw new SourceLimitException("来源文件超过 20 万字符的只读编辑上限。");
                    }
                    content.append(page);
                    if (!pager.canNext()) break;
                }
                return new LoadedText(
                        chosenName,
                        chosenExtension,
                        chosenMime,
                        content.toString(),
                        pager.encoding);
            }
        } finally {
            activeInput = null;
            activeInputDescriptor = null;
            closeQuietly(descriptor);
        }
    }

    private static String sourceError(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof SourceLimitException) return current.getMessage();
            if (current instanceof TextPager.BinaryFileException) return current.getMessage();
            if (current instanceof CharacterCodingException) {
                return "文本编码无效；支持 UTF-8 和带 BOM 的 UTF-16。";
            }
            if (current instanceof SecurityException) {
                return "没有读取权限或授权已撤销，请返回来源应用重新打开。";
            }
            if (current instanceof OutOfMemoryError) {
                return "可用内存不足，无法建立编辑副本。";
            }
        }
        String message = error.getMessage();
        if (message != null && !message.trim().isEmpty()
                && !containsPrivateLocation(message)) return message;
        return "来源文件无法读取，可能已损坏、被移动或提供方拒绝访问。";
    }

    private static String safeError(Throwable error) {
        if (error instanceof SourceLimitException) return error.getMessage();
        if (error instanceof SecurityException) return "没有所需文件权限。";
        if (error instanceof OutOfMemoryError) return "可用内存不足。";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()
                || containsPrivateLocation(message)) return "文件读写失败。";
        return message.length() > 220 ? message.substring(0, 220) : message;
    }

    private static boolean containsPrivateLocation(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("content:") || lower.contains("file:")
                || lower.contains("/") || lower.contains("\\");
    }

    private static String normalizeExtension(String input) {
        String value = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        while (value.startsWith(".")) value = value.substring(1);
        if (value.isEmpty()) return "txt";
        if (!value.matches("[a-z0-9]{1,16}")
                || !(value.equals("txt") || value.equals("csv") || value.equals("json")
                || value.equals("xml") || value.equals("md") || value.equals("markdown"))) {
            throw new IllegalArgumentException("新建文档支持 TXT、CSV、JSON、XML 和 Markdown。");
        }
        return value;
    }

    private static String templateForExtension(String extension) {
        switch (extension) {
            case "csv":
                return "名称,说明\n示例,可编辑内容\n";
            case "json":
                return "{\n  \"name\": \"\",\n  \"items\": []\n}\n";
            case "xml":
                return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                        + "<root>\n  <item></item>\n</root>\n";
            case "md":
            case "markdown":
                return "# 新文档\n\n";
            case "txt":
            default:
                return "";
        }
    }

    private static String mimeForExtension(String extension, String fallback) {
        switch (extension == null ? "" : extension.toLowerCase(Locale.ROOT)) {
            case "txt": return "text/plain";
            case "csv": return "text/csv";
            case "json": return "application/json";
            case "xml": return "application/xml";
            case "md":
            case "markdown": return "text/markdown";
            default: return cleanMime(fallback, "text/plain");
        }
    }

    private static String extensionFromMime(String mime) {
        String value = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (value.startsWith("text/markdown")) return "md";
        if (value.startsWith("text/csv")) return "csv";
        if (value.startsWith("application/json") || value.endsWith("+json")) return "json";
        if (value.startsWith("application/xml") || value.startsWith("text/xml")
                || value.endsWith("+xml")) return "xml";
        if (value.startsWith("text/plain")) return "txt";
        return "";
    }

    private static String extensionFromName(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        String value = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return value.matches("[a-z0-9]{1,16}") ? value : "";
    }

    private static String ensureExtension(String name, String extension) {
        String safe = safeName(name, "未命名");
        if (isBlank(extension)) return safe;
        String current = extensionFromName(safe);
        if (current.isEmpty()) return safe + "." + extension;
        // Preserve the source suffix. It is never replaced with Markdown.
        return safe;
    }

    private static String safeName(String value, String fallback) {
        if (value == null) return fallback;
        String cleaned = value
                .replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", "_")
                .trim();
        if (cleaned.isEmpty() || cleaned.equals(".") || cleaned.equals("..")) return fallback;
        if (cleaned.length() <= 180) return cleaned;
        int start = cleaned.length() - 180;
        if (Character.isLowSurrogate(cleaned.charAt(start))) start++;
        return cleaned.substring(start);
    }

    private static String cleanMime(String value, String fallback) {
        if (isBlank(value)) return fallback;
        String mime = value.trim().toLowerCase(Locale.ROOT);
        return mime.matches("[a-z0-9!#$&^_.+*-]+/[a-z0-9!#$&^_.+*-]+")
                ? mime : fallback;
    }

    private static boolean validDraftId(String id) {
        if (id == null) return false;
        try {
            return UUID.fromString(id).toString().equalsIgnoreCase(id);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String characterText(int count) {
        return String.format(Locale.CHINA, "%,d / %,d 字符", count, MAX_CHARS);
    }

    private void noticeLimitReached() {
        long now = System.currentTimeMillis();
        if (now - lastLimitNoticeAt < 3000L) return;
        lastLimitNoticeAt = now;
        setStatus("已达到 20 万字符上限；超出内容未加入编辑器。", ViewerButtons.Tone.WARNING);
        Toast.makeText(this, "已达到 20 万字符上限", Toast.LENGTH_SHORT).show();
    }

    private String formatTime(long time) {
        return DateFormat.getTimeFormat(this).format(new Date(time));
    }

    private static final class LoadedText {
        final String name, extension, mime, content, encoding;

        LoadedText(String name, String extension, String mime, String content, String encoding) {
            this.name = name;
            this.extension = extension;
            this.mime = mime;
            this.content = content;
            this.encoding = encoding;
        }
    }

    private static final class ExportResult {
        final boolean success, deleted;
        final String message;

        ExportResult(boolean success, boolean deleted, String message) {
            this.success = success;
            this.deleted = deleted;
            this.message = message;
        }
    }

    private static final class SourceLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        SourceLimitException(String message) {
            super(message);
        }
    }

    private static final class LimitedInputStream extends FilterInputStream {
        private final long limit;
        private long count;

        LimitedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0) account(1);
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) account(read);
            return read;
        }

        @Override public long skip(long count) throws IOException {
            long skipped = super.skip(count);
            if (skipped > 0) account(skipped);
            return skipped;
        }

        private void account(long amount) throws SourceLimitException {
            count += amount;
            if (count > limit) {
                throw new SourceLimitException("来源文件超过 1 MiB 的只读编辑上限。");
            }
        }
    }

    private final class EditorLengthFilter implements InputFilter {
        @Override public CharSequence filter(
                CharSequence source,
                int start,
                int end,
                Spanned destination,
                int destinationStart,
                int destinationEnd) {
            int retained = destination.length() - (destinationEnd - destinationStart);
            int available = Math.max(0, MAX_CHARS - retained);
            int incoming = end - start;
            if (incoming <= available) return null;
            int take = available;
            if (take > 0 && take < incoming
                    && Character.isHighSurrogate(source.charAt(start + take - 1))) {
                take--;
            }
            handler.post(TextEditorActivity.this::noticeLimitReached);
            return source.subSequence(start, start + Math.max(0, take));
        }
    }
}
