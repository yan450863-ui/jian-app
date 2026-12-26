package cn.jianapp;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.*;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import cn.jianapp.common.R;
import cn.jianui.ExpressiveUi;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ModuleManagerActivity extends Activity implements ModuleBatchSession.Listener {
    private static final int PICK = 501, PICK_FOLDER = 502;
    private ModuleBatchSession session;
    private PersonalModuleRows personal;
    private LinearLayout list, batch;
    private TextView state, importButton, folderButton, cancelButton, restartButton;
    private TextView installButton, recommendedButton, clearSelectionButton, retryButton, clearButton;
    private TextView updateCheckButton;
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private boolean checkingUpdates, updating;
    private boolean openUpdates;
    private long displayedRevision = -1;
    private AlertDialog updateDialog;
    private ModuleUpdates.Pending staged;
    private List<ModuleUpdates.Offer> available = List.of();
    private final android.os.Handler updateHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    private Context materialContext, rowButtonContext, groupContext;
    private LinearProgressIndicator progress;
    private final Map<ModuleFolderScanner.Entry, CheckBox> choices = new LinkedHashMap<>();
    private final Map<ModuleFolderScanner.Entry, TextView> outcomes = new LinkedHashMap<>();
    private ModuleFolderScanner.Result shownResult;
    private int shownRevision = -1;
    private boolean refreshing, oldBusy;
    private AlertDialog pendingDialog;

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        openUpdates = savedState == null && getIntent().getBooleanExtra("showModuleUpdates", false);
        Object retained = getLastNonConfigurationInstance();
        session = retained instanceof ModuleBatchSession ? (ModuleBatchSession) retained : new ModuleBatchSession(this);
        session.attach(this);
        personal = new PersonalModuleRows(this, savedState, this::render);
        materialContext = new ContextThemeWrapper(this, R.style.Theme_JianHostMaterial);
        rowButtonContext = new ContextThemeWrapper(materialContext,
                R.style.ThemeOverlay_JianHostMaterial_GroupRow);
        groupContext = new ContextThemeWrapper(materialContext,
                R.style.ThemeOverlay_JianHostMaterial_GroupCard);
        LinearLayout page = ToolUi.page(this, "模块管理器");
        folderButton = importAction("选择文件夹", R.drawable.ic_m3_folder, true, this::pickFolder);
        importButton = importAction("安装模块", R.drawable.ic_m3_archive, false, this::pick);
        ToolUi.add(this, page, folderButton, 0);
        ToolUi.add(this, page, importButton, 8);
        updateCheckButton = ToolUi.button(this, "检查模块更新", () -> checkModuleUpdates(true));
        ToolUi.add(this, page, updateCheckButton, 8);
        ToolUi.add(this, page, ToolUi.subtitle(this, ModuleFolderScanner.SCOPE), 8);
        state = ToolUi.status(this, session.message);
        ToolUi.add(this, page, state, 12);
        progress = new LinearProgressIndicator(materialContext);
        progress.setIndicatorColor(ToolUi.BRAND_STRONG);
        progress.setTrackColor(ToolUi.BRAND_CONTAINER);
        progress.setVisibility(View.GONE);
        progress.setIndeterminate(true);
        ToolUi.add(this, page, progress, 8);
        cancelButton = ToolUi.button(this, "取消扫描", () -> session.cancel());
        ToolUi.add(this, page, cancelButton, 8);
        restartButton = ToolUi.button(this, "重启以使模块变更生效", () -> ModuleRuntime.requestRestart(this));
        ToolUi.add(this, page, restartButton, 8);
        batch = new LinearLayout(this); batch.setOrientation(LinearLayout.VERTICAL);
        ToolUi.add(this, page, batch, 0);
        ToolUi.section(this, page, "功能列表", null);
        list = addGroup(page, 8);
    }

    private LinearLayout addGroup(LinearLayout parent, int topGap) {
        MaterialCardView group = new MaterialCardView(groupContext);
        group.setCardBackgroundColor(ToolUi.SURFACE_GROUP);
        LinearLayout content = new LinearLayout(materialContext);
        content.setOrientation(LinearLayout.VERTICAL);
        group.addView(content, new FrameLayout.LayoutParams(-1, -2));
        ToolUi.add(this, parent, group, topGap);
        return content;
    }

    private MaterialButton materialButton(Context context, String label, Runnable action) {
        MaterialButton button = new MaterialButton(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setMinimumHeight(ToolUi.dp(this, 48));
        button.setMinimumWidth(ToolUi.dp(this, 48));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private MaterialButton importAction(String label, int icon, boolean primary, Runnable action) {
        MaterialButton button = materialButton(materialContext, label, action);
        styleTonalButton(button, primary ? ExpressiveUi.Tone.LAVENDER : ExpressiveUi.Tone.BLUE, true);
        button.setTextSize(primary ? 17 : 15);
        button.setIconResource(icon);
        button.setIconTint(button.getTextColors());
        button.setIconSize(ToolUi.dp(this, primary ? 32 : 24));
        button.setIconPadding(ToolUi.dp(this, 12));
        button.setIconGravity(MaterialButton.ICON_GRAVITY_START);
        button.setCornerRadius(ToolUi.dp(this, primary ? 24 : 16));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinimumHeight(ToolUi.dp(this, primary ? 72 : 52));
        return button;
    }

    private void styleTonalButton(MaterialButton button, ExpressiveUi.Tone tone, boolean filled) {
        int[] disabled = {-android.R.attr.state_enabled};
        int[] focused = {android.R.attr.state_focused};
        int[] normal = {};
        button.setTextColor(new ColorStateList(new int[][]{disabled, normal},
                new int[]{ToolUi.DISABLED_TEXT, tone.foreground}));
        int pressed = MaterialColors.layer(tone.container, tone.foreground, .06f);
        button.setBackgroundTintList(new ColorStateList(new int[][]{disabled,
                {android.R.attr.state_pressed}, normal},
                new int[]{filled ? ToolUi.DISABLED_BG : Color.TRANSPARENT,
                        pressed, filled ? tone.container : Color.TRANSPARENT}));
        button.setStrokeWidth(ToolUi.dp(this, 2));
        button.setStrokeColor(new ColorStateList(new int[][]{disabled, focused, normal},
                new int[]{Color.TRANSPARENT, tone.foreground, Color.TRANSPARENT}));
        int ripple = ValueAnimator.areAnimatorsEnabled()
                ? MaterialColors.layer(Color.TRANSPARENT, tone.foreground, .08f)
                : Color.TRANSPARENT;
        button.setRippleColor(ColorStateList.valueOf(ripple));
    }

    private void styleCandidateRow(LinearLayout row) {
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_activated},
                ToolUi.shape(this, ToolUi.BRAND_CONTAINER, 12, 0));
        background.addState(new int[]{}, ToolUi.shape(this, Color.TRANSPARENT, 12, 0));
        row.setBackground(background);
    }

    private void addDivider(LinearLayout parent) {
        MaterialDivider divider = new MaterialDivider(materialContext);
        divider.setDividerColor(ToolUi.OUTLINE_SUBTLE);
        divider.setDividerInsetStart(ToolUi.dp(this, 16));
        divider.setDividerInsetEnd(ToolUi.dp(this, 16));
        parent.addView(divider, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override protected void onResume() { super.onResume(); refresh(true); checkModuleUpdates(false); }
    @Override protected void onSaveInstanceState(Bundle state) {
        personal.saveState(state);
        super.onSaveInstanceState(state);
    }
    @Override public Object onRetainNonConfigurationInstance() { session.detach(); return session; }
    @Override public void changed() { refresh(false); }

    private void refresh(boolean returning) {
        if (isDestroyed()) return;
        boolean busy = session.busy();
        folderButton.setEnabled(!busy && !updating); importButton.setEnabled(!busy && !updating);
        updateCheckButton.setEnabled(!busy && !checkingUpdates && !updating);
        state.setVisibility(busy || session.revision != 0 ? View.VISIBLE : View.GONE);
        updateStatus();
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        boolean cancellable = session.stage == ModuleBatchSession.Stage.SCANNING
                || session.stage == ModuleBatchSession.Stage.INSTALLING;
        cancelButton.setVisibility(cancellable ? View.VISIBLE : View.GONE);
        cancelButton.setText(session.stage == ModuleBatchSession.Stage.INSTALLING ? "停止后续安装" : "取消扫描");
        restartButton.setVisibility(session.needsRestart() && !busy ? View.VISIBLE : View.GONE);
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!busy && (returning || oldBusy || shownRevision != session.revision)) personal.reload();
        if (shownResult != session.result || shownRevision != session.revision) {
            shownResult = session.result; shownRevision = session.revision;
            buildBatch(); render();
        } else if (returning || oldBusy != busy) render();
        oldBusy = busy;
        refreshChoices();
    }

    private void updateStatus() {
        String message = session.message;
        ModuleBatchSession.Stage stage = session.stage;
        ModuleFolderScanner.Result result = session.result;
        int color = ToolUi.ON_BRAND_CONTAINER;
        int background = ToolUi.BRAND_CONTAINER;
        // Session carries plain status text. These checks only style the notice;
        // the stage and entry fields still drive the actual controls and outcomes.
        if (message.startsWith("数据包已删除")) {
            color = ToolUi.SUCCESS; background = ToolUi.SUCCESS_CONTAINER;
        } else if (message.startsWith("扫描已取消") || message.startsWith("正在取消扫描")
                || message.startsWith("当前模块完成后停止") || message.startsWith("请为每个模块")
                || (stage == ModuleBatchSession.Stage.READY && result != null && result.entries.isEmpty())) {
            color = ToolUi.WARNING; background = ToolUi.WARNING_CONTAINER;
        } else if ((stage == ModuleBatchSession.Stage.IDLE && session.revision != 0
                    && !message.startsWith("已清理本次扫描"))
                || (stage == ModuleBatchSession.Stage.RESULT && !message.startsWith("本次成功"))) {
            color = ToolUi.ERROR; background = ToolUi.ERROR_CONTAINER;
        }
        if (!TextUtils.equals(state.getText(), message)) state.setText(message);
        state.setTextColor(color);
        state.setBackgroundTintList(ColorStateList.valueOf(background));
    }

    private void pickFolder() {
        if (session.busy()) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(intent, PICK_FOLDER); }
        catch (Exception e) { ToolUi.error(this, "系统未提供文件夹选择窗口，请使用 ZIP 导入。"); }
    }
    private void pick() {
        if (session.busy()) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream", MiniPackage.MIME});
        try { startActivityForResult(intent, PICK); }
        catch (Exception e) { ToolUi.error(this, "系统未提供文件选择窗口。"); }
    }
    // Preserved for the existing single-ZIP entry and instrumentation caller.
    void inspect(Uri uri) { if (!session.busy()) session.scan(uri, false); }

    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        personal.result(request, resultCode, data);
        if (resultCode == RESULT_OK && data != null && data.getData() != null && !session.busy()) {
            if (request == PICK_FOLDER) session.scan(data.getData(), true);
            else if (request == PICK) inspect(data.getData());
        }
    }

    private void buildBatch() {
        batch.removeAllViews(); choices.clear(); outcomes.clear();
        installButton = recommendedButton = clearSelectionButton = retryButton = clearButton = null;
        if (shownResult == null) return;
        boolean hasEntries = !shownResult.entries.isEmpty();
        if (hasEntries || !shownResult.notices.isEmpty())
            ToolUi.section(this, batch, "扫描结果", null);
        if (!shownResult.notices.isEmpty()) {
            TextView notice = ToolUi.status(this, String.join("\n", shownResult.notices));
            notice.setTextColor(ToolUi.WARNING);
            notice.setBackground(ToolUi.shape(this, ToolUi.WARNING_CONTAINER, 12, 0));
            ToolUi.add(this, batch, notice, 12);
        }
        if (!hasEntries) {
            addClearButton();
            return;
        }
        ToolUi.row(this, batch,
                recommendedButton = ToolUi.button(this, "全选推荐", () -> {
                    if (!session.busy()) {
                        session.refreshRecommendations(shownResult, true); refreshChoices();
                    }
                }),
                clearSelectionButton = ToolUi.button(this, "取消全选", () -> {
                    for (ModuleFolderScanner.Entry entry : shownResult.entries) entry.selected = false;
                    refreshChoices();
                }));
        LinearLayout candidateList = addGroup(batch, 12);
        for (ModuleFolderScanner.Entry entry : shownResult.entries) {
            if (candidateList.getChildCount() > 0) addDivider(candidateList);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            styleCandidateRow(row);
            row.setPaddingRelative(ToolUi.dp(this, 12), 0, ToolUi.dp(this, 12), ToolUi.dp(this, 8));
            CheckBox choice = new MaterialCheckBox(materialContext);
            choice.setTextColor(ToolUi.TEXT_PRIMARY); choice.setTextSize(14);
            choice.setButtonTintList(ToolUi.stateColors(ToolUi.OUTLINE_INTERACTIVE, ToolUi.BRAND_STRONG));
            choice.setMinWidth(ToolUi.dp(this, 48)); choice.setMinHeight(ToolUi.dp(this, 56));
            choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            choice.setPaddingRelative(ToolUi.dp(this, 4), ToolUi.dp(this, 8), ToolUi.dp(this, 8), ToolUi.dp(this, 8));
            choice.setLineSpacing(ToolUi.dp(this, 2), 1);
            choice.setOnCheckedChangeListener((button, checked) -> {
                if (refreshing || session.busy()) return;
                if (checked) for (ModuleFolderScanner.Entry other : shownResult.entries)
                    if (other != entry && other.id.equals(entry.id)) other.selected = false;
                entry.selected = checked && entry.selectable();
                refreshChoices();
            });
            row.addView(choice, new LinearLayout.LayoutParams(-1, -2)); choices.put(entry, choice);
            ToolUi.add(this, row, ToolUi.subtitle(this, "来源：" + entry.source), 0);
            TextView outcome = ToolUi.subtitle(this, ""); outcomes.put(entry, outcome);
            ToolUi.add(this, row, outcome, 4);
            candidateList.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        installButton = materialButton(materialContext, "导入所选（0）", this::confirmSelected);
        LinearLayout.LayoutParams installParams = new LinearLayout.LayoutParams(-2, -2);
        installParams.topMargin = ToolUi.dp(this, 12);
        batch.addView(installButton, installParams);
        retryButton = ToolUi.button(this, "重新选择失败项", () -> {
            Set<String> ids = new HashSet<>();
            for (ModuleFolderScanner.Entry entry : shownResult.entries) {
                entry.selected = (entry.failed || entry.skipped) && entry.selectable() && ids.add(entry.id);
            }
            refreshChoices();
        });
        ToolUi.add(this, batch, retryButton, 8);
        addClearButton();
    }

    private void addClearButton() {
        clearButton = ToolUi.button(this, "清理本次扫描", () -> session.clear());
        ToolUi.add(this, batch, clearButton, 8);
    }

    private void refreshChoices() {
        if (clearButton != null) clearButton.setEnabled(!session.busy());
        if (shownResult == null || installButton == null) return;
        refreshing = true;
        int count = 0; boolean retry = false;
        for (ModuleFolderScanner.Entry entry : shownResult.entries) {
            CheckBox choice = choices.get(entry);
            if (choice == null) continue;
            String version = entry.version.isEmpty() ? "" : " v" + entry.version;
            String current = entry.installedVersion.isEmpty() ? "未安装" : "已装 v" + entry.installedVersion;
            String statusText = status(entry);
            boolean repeatVersion = entry.succeeded && entry.version.equals(entry.installedVersion);
            String label = entry.title + version + (entry.id.isEmpty() ? "" : " · " + entry.id)
                    + "\n" + (repeatVersion ? "" : current + " · ") + statusText;
            int statusEnd = label.length();
            if (entry.pack != null) label += " · " + size(entry.pack.bytes);
            if (entry.local != null) label += "\n个人模块 · " + (entry.storage ? "本地存储 · " : "") + "离线运行";
            SpannableString styledLabel = new SpannableString(label);
            styledLabel.setSpan(new ForegroundColorSpan(candidateStatusColor(entry, statusText)),
                    statusEnd - statusText.length(), statusEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            choice.setText(styledLabel);
            choice.setEnabled(!session.busy() && entry.selectable());
            choice.setChecked(entry.selected && entry.selectable());
            boolean checked = choice.isChecked();
            ((View) choice.getParent()).setActivated(checked);
            if (checked) count++;
            TextView outcome = outcomes.get(entry);
            String resultText = entry.outcome;
            outcome.setText(entry.succeeded ? "" : resultText.isEmpty() ? entry.problem : resultText);
            outcome.setTextColor("等待安装".equals(resultText) ? ToolUi.WARNING
                    : "正在校验与安装…".equals(resultText) ? ToolUi.ON_BRAND_CONTAINER
                    : candidateStatusColor(entry, statusText));
            outcome.setVisibility(outcome.length() == 0 ? View.GONE : View.VISIBLE);
            retry |= (entry.failed || entry.skipped) && entry.selectable();
        }
        refreshing = false;
        installButton.setText("导入所选（" + count + "）");
        installButton.setEnabled(!session.busy() && count > 0);
        recommendedButton.setEnabled(!session.busy()); clearSelectionButton.setEnabled(!session.busy());
        retryButton.setEnabled(!session.busy());
        retryButton.setVisibility(retry ? View.VISIBLE : View.GONE);
    }

    private String status(ModuleFolderScanner.Entry entry) {
        if (entry.succeeded) return "安装成功";
        if (entry.failed) return "安装失败";
        if (entry.local != null) {
            if (!entry.problem.isEmpty()) return "已安装";
            return entry.local.isFile() ? "请手动选择" : "缓存已失效，请重新扫描";
        }
        if (entry.pack == null) return entry.incompatible ? "不兼容" : "损坏或无法读取";
        if (!entry.pack.archive.isFile()) return "缓存已失效，请重新扫描";
        if (!entry.installedVersion.isEmpty()) {
            try {
                int compared = ModuleBatchPolicy.compareVersions(entry.version, entry.installedVersion);
                if (compared == 0) return "重复 · 同版覆盖需确认";
                if (compared < 0) return "降级 · 需手动选择并确认";
            } catch (IllegalArgumentException e) { return "已装版本异常 · 需确认"; }
        }
        if (entry.recommended) return "可安装 · 推荐";
        for (ModuleFolderScanner.Entry other : shownResult.entries) {
            if (other == entry) break;
            if (other.pack != null && other.id.equals(entry.id) && other.version.equals(entry.version))
                return "重复来源 · 可手动选择";
        }
        return "可安装 · 非推荐版本";
    }

    private int candidateStatusColor(ModuleFolderScanner.Entry entry, String statusText) {
        if (entry.succeeded) return ToolUi.SUCCESS;
        if (entry.local != null && !entry.failed) return ToolUi.TEXT_SECONDARY;
        if (entry.failed || (entry.pack == null && !entry.incompatible)) return ToolUi.ERROR;
        if (entry.incompatible || entry.skipped) return ToolUi.WARNING;
        if (statusText.contains("确认") || statusText.contains("缓存已失效")) return ToolUi.WARNING;
        return ToolUi.TEXT_SECONDARY;
    }

    private void confirmSelected() {
        if (session.busy() || shownResult == null) return;
        session.refreshRecommendations(shownResult, false);
        List<ModuleFolderScanner.Entry> selected = new ArrayList<>();
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (ModuleFolderScanner.Entry entry : shownResult.entries) {
            if (!entry.selected || !entry.selectable()) continue;
            selected.add(entry);
            int titleStart = text.length();
            text.append(entry.title);
            text.setSpan(new StyleSpan(Typeface.BOLD), titleStart, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append("（").append(entry.id).append("）\n");
            if (entry.installedVersion.isEmpty()) text.append("未安装 → v").append(entry.version);
            else {
                text.append('v').append(entry.installedVersion).append(" → v").append(entry.version);
                int warningStart = text.length();
                try {
                    int compared = ModuleBatchPolicy.compareVersions(entry.version, entry.installedVersion);
                    if (compared == 0) text.append(" · 覆盖同版");
                    else if (compared < 0) text.append(" · 降级");
                } catch (IllegalArgumentException e) { text.append(" · 替换异常版本"); }
                if (text.length() > warningStart) text.setSpan(new ForegroundColorSpan(ToolUi.WARNING),
                        warningStart, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (entry.local != null) {
                text.append("\n个人模块 · 离线运行").append(entry.storage ? " · 本地存储" : "");
                if (entry.author == null) text.append("\n没有作者签名，请只安装信任的程序。");
                else {
                    text.append("\n签名校验通过 · ").append(entry.author.host())
                            .append("\n公钥 SHA-256\n").append(entry.author.fingerprint())
                            .append("\n首次使用请向作者核对指纹。安装后可在模块菜单订阅更新。");
                }
                if (entry.reviewed != null) text.append("\n将替换“").append(entry.reviewed.info.name)
                        .append("”，新程序可读取其本地数据。");
                text.append("\n文件摘要 ").append(entry.digest, 0, 16).append("…");
            }
            text.append("\n来源：").append(entry.source).append("\n\n");
        }
        refreshChoices();
        if (selected.isEmpty()) return;
        text.append("将逐项安装，保留个人资料。单项失败不会撤销已安装项。");
        pendingDialog = new AlertDialog.Builder(this).setTitle("确认安装 " + selected.size() + " 项")
                .setMessage(text).setNegativeButton("返回选择", null)
                .setPositiveButton("确认安装", (dialog, which) -> session.install(selected)).show();
        pendingDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ToolUi.BRAND_STRONG);
    }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        if (displayedRevision != -1 && displayedRevision != ModuleUpdates.revision() && !updating)
            checkModuleUpdates(false);
        if (!personal.warning().isEmpty()) {
            ToolUi.add(this, list, ToolUi.status(this, personal.warning()), 8);
            ToolUi.add(this, list, ToolUi.button(this, "重新读取", personal::reload), 8);
        }
        for (PersonalModuleRows.Row item : personal.rows()) addPersonal(item);
        for (String id : ModuleRegistry.IDS) {
            ModuleRegistry.Module module = ModuleRegistry.find(this, id);
            if (list.getChildCount() > 0) addDivider(list);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(ToolUi.dp(this, 64));
            row.setPaddingRelative(ToolUi.dp(this, 16), ToolUi.dp(this, 4), ToolUi.dp(this, 8), ToolUi.dp(this, 4));
            row.addView(AppIcons.image(this, ToolUi.icon(id), ExpressiveUi.Tone.LAVENDER.foreground, 24),
                    new LinearLayout.LayoutParams(ToolUi.dp(this, 24), ToolUi.dp(this, 24)));
            LinearLayout words = new LinearLayout(this); words.setOrientation(LinearLayout.VERTICAL);
            TextView title = ToolUi.text(this, ModuleRegistry.title(id), 16);
            title.setTypeface(null, Typeface.BOLD); ToolUi.add(this, words, title, 0);
            TextView details = ToolUi.subtitle(this, module == null ? "未添加"
                    : "已启用 · v" + module.version + " · " + size(module.bytes));
            if (module != null) {
                SpannableString installed = new SpannableString(details.getText());
                installed.setSpan(new ForegroundColorSpan(ToolUi.SUCCESS), 0, "已启用".length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                details.setText(installed);
            }
            ToolUi.add(this, words, details, 4);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginStart(ToolUi.dp(this, 12)); row.addView(words, params);
            MaterialButton open = materialButton(rowButtonContext, module == null ? "添加功能" : "打开", () -> {
                if (!session.busy()) { if (module == null) pick(); else ModuleRegistry.launch(this, module, null, null); }
            });
            styleTonalButton(open, ExpressiveUi.Tone.BLUE, false);
            int actionPadding = ToolUi.dp(this, 8);
            open.setPaddingRelative(actionPadding, open.getPaddingTop(), actionPadding, open.getPaddingBottom());
            open.setGravity(Gravity.CENTER);
            open.setEnabled(!session.busy());
            LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(-2, -2);
            openParams.setMarginStart(ToolUi.dp(this, 4));
            row.addView(open, openParams);
            if (module != null) {
                ImageButton more = AppIcons.button(this, "more", "管理“" + ModuleRegistry.title(id) + "”", () -> {});
                more.setEnabled(!session.busy());
                more.setOnClickListener(view -> {
                    if (session.busy()) return;
                    PopupMenu menu = new PopupMenu(this, view);
                    menu.getMenu().add("更新数据包").setOnMenuItemClickListener(item -> { pick(); return true; });
                    SpannableString removeLabel = new SpannableString("移除功能");
                    removeLabel.setSpan(new ForegroundColorSpan(ToolUi.ERROR), 0, removeLabel.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    menu.getMenu().add(removeLabel).setOnMenuItemClickListener(item -> { remove(id); return true; });
                    menu.show();
                });
                LinearLayout.LayoutParams paramsMore = new LinearLayout.LayoutParams(ToolUi.dp(this, 48), ToolUi.dp(this, 48));
                row.addView(more, paramsMore);
            }
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private boolean alive() { return !isFinishing() && !isDestroyed(); }

    private void subscription(PersonalModuleRows.Row item) {
        if (updating || session.busy()) return;
        AuthorSource author = item.author();
        boolean enable = !item.subscribed();
        updateDialog = new AlertDialog.Builder(this)
                .setTitle(enable ? "订阅“" + item.name() + "”更新？" : "管理“" + item.name() + "”订阅")
                .setMessage("作者发布地址\n" + author.feed() + "\n\n公钥指纹（SHA-256）\n" + author.fingerprint()
                        + "\n\n请向作者核对指纹。订阅后，打开首页或模块管理器时会定期访问此地址。作者服务器可见网络请求。下载和安装均需你确认。")
                .setNegativeButton("返回", null)
                .setPositiveButton(enable ? "订阅并检查" : "取消订阅", (dialog, which) -> {
                    busy("正在保存订阅…");
                    updateWorker.execute(() -> {
                        try {
                            author.subscribe(getApplicationContext(), item.id(), item.hash(), enable);
                            ModuleUpdates.invalidate();
                            updateHandler.post(() -> {
                                if (!alive()) return;
                                idle();
                                personal.reload();
                                available = List.of();
                                if (enable) checkModuleUpdates(true);
                                else {
                                    Toast.makeText(this, "已取消订阅", Toast.LENGTH_SHORT).show();
                                    checkModuleUpdates(false);
                                }
                            });
                        } catch (Exception failure) { error(failure, "无法核对作者签名。"); }
                    });
                }).show();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || session == null || updating || checkingUpdates || session.busy()) return;
        if (displayedRevision != ModuleUpdates.revision()) checkModuleUpdates(false);
        else if (openUpdates && !available.isEmpty()) {
            openUpdates = false;
            updateCheckButton.performClick();
        }
    }

    private void checkModuleUpdates(boolean manual) {
        if (!alive() || checkingUpdates || updating || session.busy()) return;
        checkingUpdates = true;
        updateCheckButton.setEnabled(false);
        updateCheckButton.setText("正在检查模块更新…");
        ModuleUpdates.request(this, manual, report -> {
            if (!alive()) return;
            checkingUpdates = false;
            if (updating) return;
            displayedRevision = ModuleUpdates.revision();
            available = report.offers();
            if (available.isEmpty()) openUpdates = false;
            updateCheckButton.setEnabled(!session.busy());
            updateCheckButton.setText(available.isEmpty() ? "检查模块更新" : available.size() + " 个模块可更新 · 查看");
            updateCheckButton.setOnClickListener(v -> {
                if (available.isEmpty() || displayedRevision != ModuleUpdates.revision()) checkModuleUpdates(true);
                else showUpdates(report);
            });
            if (session.busy() || !hasWindowFocus()) return;
            if (!available.isEmpty()) { openUpdates = false; showUpdates(report); }
            else if (manual) Toast.makeText(this, report.summary(), Toast.LENGTH_LONG).show();
        });
    }

    private void showUpdates(ModuleUpdates.Report report) {
        if (!alive() || updating || session.busy() || updateDialog != null && updateDialog.isShowing()) return;
        List<ModuleUpdates.Offer> offers = report.offers();
        String[] labels = new String[offers.size()];
        for (int i = 0; i < offers.size(); i++)
            labels[i] = offers.get(i).title() + "\n" + offers.get(i).details();
        if (!report.failed().isEmpty()) Toast.makeText(this, report.summary(), Toast.LENGTH_LONG).show();
        updateDialog = new AlertDialog.Builder(this).setTitle("选择要下载的更新")
                .setItems(labels, (d, i) -> download(offers.get(i)))
                .setNeutralButton("重新检查", (d, w) -> checkModuleUpdates(true))
                .setNegativeButton("稍后", null).show();
    }

    private void busy(String label) {
        updating = true;
        updateCheckButton.setEnabled(false);
        updateCheckButton.setText(label);
        importButton.setEnabled(false);
        folderButton.setEnabled(false);
    }

    private void idle() {
        updating = false;
        boolean enabled = !session.busy();
        importButton.setEnabled(enabled);
        folderButton.setEnabled(enabled);
        updateCheckButton.setEnabled(enabled && !checkingUpdates);
        updateCheckButton.setText(available.isEmpty() ? "检查模块更新" : available.size() + " 个模块可更新 · 查看");
    }

    private void error(Exception failure, String fallback) {
        updateHandler.post(() -> {
            if (!alive()) return;
            idle();
            String message = failure instanceof MiniPackage.Failure || failure instanceof MiniStore.Conflict
                    ? failure.getMessage() : fallback;
            ToolUi.error(this, message);
        });
    }

    private void discard() {
        if (staged != null) {
            var unused = staged;
            staged = null;
            updateWorker.execute(unused::close);
        }
    }

    private void download(ModuleUpdates.Offer offer) {
        if (updating || session.busy() || !alive()) return;
        busy("正在下载并验证…");
        updateWorker.execute(() -> {
            try {
                var ready = offer.download(getApplicationContext());
                updateHandler.post(() -> {
                    if (!alive()) { new Thread(ready::close, "module-cleanup").start(); return; }
                    staged = ready;
                    if (session.busy() || !hasWindowFocus()) { discard(); idle(); return; }
                    updateDialog = new AlertDialog.Builder(this)
                            .setTitle("安装“" + offer.title() + "”更新？")
                            .setMessage(offer.details() + "\n\n" + ready.message())
                            .setNegativeButton("取消", null)
                            .setPositiveButton("安装更新", (d, w) -> {
                                staged = null;
                                busy("正在安装更新…");
                                updateWorker.execute(() -> {
                                    try (ready) {
                                        ready.install();
                                        ModuleUpdates.invalidate();
                                        updateHandler.post(() -> {
                                            if (!alive()) return;
                                            available = List.of();
                                            idle();
                                            refresh(true);
                                            Toast.makeText(this, "已更新“" + offer.title() + "”", Toast.LENGTH_SHORT).show();
                                            checkModuleUpdates(false);
                                        });
                                    } catch (Exception failed) { error(failed, "未能安装更新，请检查空间和当前版本。"); }
                                });
                            }).setOnDismissListener(d -> {
                                if (staged != null) { discard(); idle(); }
                            }).show();
                });
            } catch (Exception failure) { error(failure, "下载或验证失败，原版本已保留。请检查更新来源和网络。"); }
        });
    }
    private void addPersonal(PersonalModuleRows.Row item) {
        if (list.getChildCount() > 0) addDivider(list);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(ToolUi.dp(this, 64));
        row.setPaddingRelative(ToolUi.dp(this, 16), ToolUi.dp(this, 4), ToolUi.dp(this, 8), ToolUi.dp(this, 4));
        row.addView(AppIcons.image(this, "modules", ExpressiveUi.Tone.LAVENDER.foreground, 24),
                new LinearLayout.LayoutParams(ToolUi.dp(this, 24), ToolUi.dp(this, 24)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView title = ToolUi.text(this, item.name(), 16);
        title.setTypeface(null, Typeface.BOLD);
        ToolUi.add(this, words, title, 0);
        ToolUi.add(this, words, ToolUi.subtitle(this, item.source() + " · v" + item.version()
                + (item.author() == null ? "" : item.subscribed() ? " · 已订阅" : " · 可订阅")), 4);
        if (!item.problem().isEmpty()) ToolUi.add(this, words, ToolUi.subtitle(this, item.problem()), 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMarginStart(ToolUi.dp(this, 12));
        row.addView(words, lp);
        MaterialButton open = materialButton(rowButtonContext, "打开", () -> { if (!session.busy()) personal.open(item); });
        styleTonalButton(open, ExpressiveUi.Tone.BLUE, false);
        open.setContentDescription("打开“" + item.name() + "”");
        open.setPaddingRelative(ToolUi.dp(this, 8), open.getPaddingTop(), ToolUi.dp(this, 8), open.getPaddingBottom());
        open.setEnabled(!session.busy() && item.problem().isEmpty());
        row.addView(open, new LinearLayout.LayoutParams(-2, -2));
        ImageButton more = AppIcons.button(this, "more", "管理“" + item.name() + "”", () -> {});
        more.setEnabled(!session.busy());
        more.setOnClickListener(view -> {
            if (session.busy()) return;
            PopupMenu menu = new PopupMenu(this, view);
            if (item.author() != null)
                menu.getMenu().add(item.subscribed() ? "管理作者订阅" : "订阅作者更新")
                        .setOnMenuItemClickListener(option -> { subscription(item); return true; });
            if (!item.legacy() && "本地文件".equals(item.source()))
                menu.getMenu().add("更新模块").setOnMenuItemClickListener(option -> { pick(); return true; });
            if (!item.legacy() && item.problem().isEmpty()) {
                menu.getMenu().add("分享模块包").setOnMenuItemClickListener(option -> { personal.send(item, false); return true; });
                menu.getMenu().add("保存模块包").setOnMenuItemClickListener(option -> { personal.send(item, true); return true; });
            }
            if (item.restoreVersion() != 0) menu.getMenu().add(PersonalModuleRows.restoreTitle(item))
                    .setOnMenuItemClickListener(option -> { personal.confirm(item, true); return true; });
            menu.getMenu().add("移除模块").setOnMenuItemClickListener(option -> { personal.confirm(item, false); return true; });
            menu.show();
        });
        row.addView(more, new LinearLayout.LayoutParams(ToolUi.dp(this, 48), ToolUi.dp(this, 48)));
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private String size(long bytes) {
        if (bytes < 1024) return "小于 1 KB";
        if (bytes < 1048576) return String.format(Locale.CHINA, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.CHINA, "%.1f MB", bytes / 1048576.0);
    }
    private void remove(String id) {
        if (session.busy()) return;
        pendingDialog = new AlertDialog.Builder(this).setTitle("移除“" + ModuleRegistry.title(id) + "”？")
                .setMessage("移除引擎及资源，功能入口将停用。保留你的设置和保存的文档、视频；以后可重新导入 ZIP。")
                .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> session.remove(id)).show();
        pendingDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ToolUi.ERROR);
    }
    @Override public void onBackPressed() {
        if (session.busy()) {
            if (session.stage == ModuleBatchSession.Stage.REMOVING) {
                Toast.makeText(this, "正在移除模块，请稍候", Toast.LENGTH_SHORT).show(); return;
            }
            pendingDialog = new AlertDialog.Builder(this).setTitle("停止本次操作？")
                    .setMessage(session.stage == ModuleBatchSession.Stage.SCANNING
                            ? "取消扫描并清理临时文件。" : "当前模块完成后停止；已成功的模块会保留。")
                    .setNegativeButton("继续", null).setPositiveButton("停止", (dialog, which) -> session.cancel()).show();
            return;
        }
        super.onBackPressed();
    }
    @Override protected void onDestroy() {
        session.detach();
        personal.close();
        if (pendingDialog != null) pendingDialog.dismiss();
        if (!isChangingConfigurations()) session.dispose();
        if (updateDialog != null) updateDialog.dismiss();
        discard();
        // Let a confirmed install finish. In-flight downloads clean up in their callback.
        updateWorker.shutdown();
        super.onDestroy();
    }
}




