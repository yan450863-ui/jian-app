package cn.jianapp;

import cn.jianui.JianUi;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** On-device backup of installed APKs via the system's Save As picker. */
public final class ExportApkActivity extends Activity {
    private static final int SAVE_PACKAGE = 42;
    private static final int BG = ToolUi.BACKGROUND, WHITE = ToolUi.TEXT_PRIMARY, MUTED = ToolUi.TEXT_SECONDARY, BLUE = ToolUi.BRAND_STRONG;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<ApkExporter.Snapshot> apps = new ArrayList<>(), visible = new ArrayList<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private Context materialContext;
    private TextInputLayout searchField;
    private EditText search;
    private CheckBox includeSystem;
    private TextView status, empty, cancel, refresh;
    private ProgressBar progress;
    private ListView list;
    private AppAdapter adapter;
    private boolean busy, loading;
    private String pendingPackage;
    private long pendingVersion, pendingUpdated;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        buildUi();
        if (state != null) {
            pendingPackage = state.getString("package");
            pendingVersion = state.getLong("version");
            pendingUpdated = state.getLong("updated");
            search.setText(state.getString("search", ""));
            includeSystem.setChecked(state.getBoolean("system"));
            if (state.getBoolean("exporting")) {
                new MaterialAlertDialogBuilder(materialContext).setTitle("上次导出已中断")
                        .setMessage("请删除上次未完成的文件，再重新导出。导出大应用时请保持本页面打开。")
                        .setPositiveButton("知道了", null).show();
            }
        }
        loadApps();
    }

    private void buildUi() {
        materialContext=new ContextThemeWrapper(this,cn.jianapp.common.R.style.Theme_JianHostMaterial);
        getWindow().setStatusBarColor(ToolUi.SHELL);getWindow().setNavigationBarColor(ToolUi.SHELL);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());int bottom=bars.bottom;if(insets.isVisible(WindowInsets.Type.ime()))bottom=Math.max(bottom,insets.getInsets(WindowInsets.Type.ime()).bottom);v.setPadding(bars.left,bars.top,bars.right,bottom);return insets;});
        ToolUi.header(this,root,"导出安装包");
        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setPadding(dp(20),dp(12),dp(20),dp(16));page.setFocusableInTouchMode(true);
        root.addView(page,new LinearLayout.LayoutParams(-1,0,1));
        searchField=new TextInputLayout(materialContext);searchField.setHint("搜索应用名称或包名");
        search=new TextInputEditText(searchField.getContext());search.setSingleLine(true);search.setMinimumHeight(dp(48));
        searchField.addView(search,new LinearLayout.LayoutParams(-1,-2));ToolUi.add(this,page,searchField,0);
        LinearLayout filters=new LinearLayout(this);filters.setGravity(Gravity.CENTER_VERTICAL);
        includeSystem=new MaterialCheckBox(materialContext);includeSystem.setText("显示系统应用");includeSystem.setMinimumHeight(dp(48));filters.addView(includeSystem,new LinearLayout.LayoutParams(0,-2,1));
        refresh=action("刷新",this::loadApps);filters.addView(refresh,new LinearLayout.LayoutParams(-2,-2));ToolUi.add(this,page,filters,4);
        TextView jobs=action("后台任务",this::showBackgroundTasks); ToolUi.add(this,page,jobs,4);
        status=ToolUi.status(this,"正在读取应用列表…");status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);ToolUi.add(this,page,status,6);
        progress=new LinearProgressIndicator(materialContext);progress.setMax(100);progress.setVisibility(View.GONE);ToolUi.add(this,page,progress,6);
        cancel=action("取消导出",()->{cancelled.set(true);cancel.setEnabled(false);status.setText("正在取消…");});cancel.setVisibility(View.GONE);
        LinearLayout.LayoutParams cancelParams=new LinearLayout.LayoutParams(-2,-2);cancelParams.topMargin=dp(8);cancelParams.gravity=Gravity.START;page.addView(cancel,cancelParams);
        FrameLayout content=new FrameLayout(this);LinearLayout.LayoutParams contentParams=new LinearLayout.LayoutParams(-1,0,1);contentParams.topMargin=dp(12);page.addView(content,contentParams);
        list=new ListView(this);list.setDivider(new android.graphics.drawable.ColorDrawable(ToolUi.LINE));list.setDividerHeight(dp(1));list.setCacheColorHint(BG);list.setClipToPadding(false);list.setPadding(0,0,0,dp(8));
        adapter=new AppAdapter();list.setAdapter(adapter);list.setOnItemClickListener((p,v,position,id)->{if(!busy)select(visible.get(position));});content.addView(list,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout emptyState=new LinearLayout(this);emptyState.setOrientation(LinearLayout.VERTICAL);emptyState.setGravity(Gravity.CENTER);emptyState.setPadding(dp(20),dp(24),dp(20),dp(24));
        emptyState.addView(AppIcons.image(this,"package",MUTED,32),new LinearLayout.LayoutParams(dp(44),dp(44)));
        empty=ToolUi.text(this,"正在读取…",14);empty.setGravity(Gravity.CENTER);ToolUi.add(this,emptyState,empty,14);content.addView(emptyState,new FrameLayout.LayoutParams(-1,-1));list.setEmptyView(emptyState);
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){filter();}public void afterTextChanged(Editable e){}});
        includeSystem.setOnCheckedChangeListener((button,checked)->filter());setContentView(root);
    }

    private void loadApps() {
        if (busy || loading) return;
        loading = true;
        refresh.setEnabled(false);
        status.setText("正在读取应用列表…");
        worker.execute(() -> {
            List<ApkExporter.Snapshot> loaded = new ArrayList<>();
            String error = null;
            try {
                PackageManager pm = getPackageManager();
                for (PackageInfo info : pm.getInstalledPackages(0)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    try { loaded.add(new ApkExporter.Snapshot(pm, info)); }
                    catch (IOException | RuntimeException ignored) { /* Unreadable packages cannot be backed up. */ }
                }
                Collator collator = Collator.getInstance(Locale.CHINA);
                loaded.sort((a, b) -> collator.compare(a.label, b.label));
            } catch (Exception e) { error = "无法读取应用列表，请刷新重试。"; }
            String failure = error;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                loading = false;
                refresh.setEnabled(!busy);
                apps.clear(); apps.addAll(loaded);
                filter();
                if (failure != null && !busy) {
                    status.setText(failure);
                    ToolUi.statusTone(this, status, ToolUi.ERROR, ToolUi.ERROR_CONTAINER);
                    empty.setText("请刷新列表");
                }
            });
        });
    }

    private void filter() {
        if (adapter == null) return;
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        visible.clear();
        for (ApkExporter.Snapshot app : apps) {
            if (!includeSystem.isChecked() && app.system) continue;
            if (app.label.toLowerCase(Locale.ROOT).contains(query) || app.packageName.toLowerCase(Locale.ROOT).contains(query)) visible.add(app);
        }
        adapter.notifyDataSetChanged();
        if (!busy && !loading) {
            status.setText("可导出 " + visible.size() + " 个应用");
            ToolUi.statusTone(this, status, ToolUi.MUTED, ToolUi.SURFACE_GROUP);
            empty.setText(query.isEmpty() ? "没有可导出的应用\n可尝试显示系统应用或刷新列表" : "没有找到匹配的应用");
        }
    }

    private void select(ApkExporter.Snapshot app) {
        String details = app.label + "\n" + app.packageName + "\n版本 " + app.version + " · " + size(app.totalBytes) + "\n\n";
        details += app.split()
                ? "这个应用包含 " + app.paths.length + " 个安装文件，将完整导出为 .apks。恢复时需要支持拆分 APK 的安装工具（如 SAI），不能直接当作单个 APK 安装。"
                : "将导出原始 APK，保留应用原签名。";
        details += "\n\n不包含应用数据。不同手机的系统或处理器可能不兼容。";
        if (app.system) details += "\n系统应用可能依赖当前手机系统，导出后不一定能在其他设备使用。";
        new MaterialAlertDialogBuilder(materialContext).setTitle("导出安装包").setMessage(details)
                .setNegativeButton("取消", null).setPositiveButton("选择保存位置", (dialog, which) -> {
                    pendingPackage = app.packageName; pendingVersion = app.versionCode; pendingUpdated = app.updatedAt;
                    ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(), 0);
                    Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(app.mime()).putExtra(Intent.EXTRA_TITLE, app.fileName()).putExtra(Intent.EXTRA_LOCAL_ONLY, true);
                    try { startActivityForResult(save, SAVE_PACKAGE); }
                    catch (ActivityNotFoundException e) { pendingPackage = null; showError("未找到系统保存窗口，请检查手机是否禁用了“文件”应用。"); }
                }).show();
    }

    private void showBackgroundTasks() {
        ApkExportTasks tasks=ApkExportTasks.get(this);
        List<ApkExportTasks.Item> items=tasks.list();
        if(items.isEmpty()){new MaterialAlertDialogBuilder(materialContext).setTitle("后台导出任务").setMessage("暂无任务。通过自动化接入的导出会显示在这里。").setPositiveButton("知道了",null).show();return;}
        CharSequence[] labels=new CharSequence[items.size()];
        for(int i=0;i<items.size();i++)labels[i]=items.get(i).packageName+"\n"+items.get(i).message;
        new MaterialAlertDialogBuilder(materialContext).setTitle("后台导出任务").setItems(labels,(dialog,index)->{
            ApkExportTasks.Item item=items.get(index);
            MaterialAlertDialogBuilder detail=new MaterialAlertDialogBuilder(materialContext).setTitle(item.packageName)
                    .setMessage(item.message).setNegativeButton("返回",null);
            if(!item.state.terminal()) detail.setPositiveButton("取消导出",(d,w)->{try{tasks.cancel(item.id);}catch(UnsupportedOperationException finishing){showError("文件已完成，正在保存任务记录，请稍后查看。");}});
            else if(item.state==cn.jianapp.contract.TaskState.COMPLETED&&!item.deleted){
                detail.setPositiveButton("分享",(d,w)->share(tasks.uri(item.id),item.mime));
                detail.setNeutralButton("删除结果",(d,w)->new MaterialAlertDialogBuilder(materialContext).setTitle("删除应用内导出副本？")
                        .setMessage("不影响已安装应用或已另存的文件；旧结果链接将不可读。").setNegativeButton("返回",null)
                        .setPositiveButton("删除",(confirm,which)->tasks.deleteResult(item.id)).show());
            }
            detail.show();
        }).setNegativeButton("关闭",null).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE_PACKAGE) return;
        if (result != RESULT_OK || data == null || data.getData() == null) { pendingPackage = null; return; }
        if (pendingPackage == null) { showError("导出信息已失效，请重新选择应用。"); return; }
        String pkg = pendingPackage;
        long version = pendingVersion, updated = pendingUpdated;
        pendingPackage = null;
        Uri destination = data.getData();
        cancelled.set(false);
        setBusy(true);
        status.setText("正在导出，请保持本页面打开…");
        worker.execute(() -> export(pkg, version, updated, destination));
    }

    private void export(String pkg, long version, long updated, Uri destination) {
        ApkExporter.Snapshot snapshot = null;
        String error = null;
        boolean wasCancelled = false;
        boolean cleaned = true;
        try {
            snapshot = ApkExporter.inspect(getPackageManager(), pkg);
            if (snapshot.versionCode != version || snapshot.updatedAt != updated)
                throw new IOException("应用已经更新，请刷新列表后重新导出。");
            long[] last = {0};
            try (OutputStream out = getContentResolver().openOutputStream(destination, "wt")) {
                if (out == null) throw new IOException("无法写入所选位置。");
                ApkExporter.write(snapshot, out, cancelled, (done, total) -> {
                    long now = SystemClock.elapsedRealtime();
                    if (now - last[0] < 100 && done < total) return;
                    last[0] = now;
                    int percent = (int)Math.min(100, done * 100.0 / total);
                    runOnUiThread(() -> {
                        if (!isDestroyed() && busy && !cancelled.get()) {
                            progress.setProgress(percent);
                            status.setText("正在保存 " + percent + "% · " + size(done) + " / " + size(total));
                        }
                    });
                });
            }
            if (cancelled.get()) throw new CancellationException();
            ApkExporter.assertUnchanged(getPackageManager(), snapshot);
        } catch (CancellationException e) { wasCancelled = true; }
        catch (Exception e) { error = e instanceof IOException ? e.getMessage() : "无法导出，请检查保存位置和剩余空间后重试。"; }
        if (error != null || wasCancelled) {
            try { cleaned = DocumentsContract.deleteDocument(getContentResolver(), destination); }
            catch (Exception ignored) { cleaned = false; }
        }
        String failure = error;
        boolean stopped = wasCancelled, removed = cleaned;
        ApkExporter.Snapshot result = snapshot;
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            setBusy(false);
            if (failure != null || stopped) {
                status.setText(stopped ? "已取消导出" : "导出失败");
                if (stopped && removed) ToolUi.statusTone(this, status, ToolUi.MUTED, ToolUi.SURFACE_GROUP);
                else ToolUi.statusTone(this, status, ToolUi.ERROR, ToolUi.ERROR_CONTAINER);
                String explanation = stopped ? "导出已取消。" : failure;
                if (!removed) explanation += "\n所选位置不支持自动清理，请手动删除未完成的安装包。";
                if (!stopped || !removed) showError(explanation);
            } else {
                status.setText("已保存安装包");
                ToolUi.statusTone(this, status, ToolUi.SUCCESS, ToolUi.SUCCESS_CONTAINER);
                String name = displayName(destination, result.fileName());
                new MaterialAlertDialogBuilder(materialContext).setTitle("导出完成").setMessage(name +
                        (result.split() ? "\n\n这是拆分安装包，需要使用 SAI 等拆分安装工具打开。" : "\n\n已保存到你选择的位置。"))
                        .setPositiveButton("完成", null).setNeutralButton("分享", (dialog, which) -> share(destination, result.mime())).show();
            }
        });
    }

    private String displayName(Uri uri, String fallback) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) { }
        return fallback;
    }
    private void share(Uri uri, String mime) {
        Intent intent = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("安装包", uri));
        try { startActivity(Intent.createChooser(intent, "分享安装包")); }
        catch (ActivityNotFoundException e) { showError("没有可接收安装包的应用，文件已经保存。"); }
    }
    private void setBusy(boolean active) {
        busy = active;
        searchField.setEnabled(!active); includeSystem.setEnabled(!active); list.setEnabled(!active);
        refresh.setEnabled(!active && !loading);
        cancel.setVisibility(active ? View.VISIBLE : View.GONE); cancel.setEnabled(active);
        progress.setVisibility(active ? View.VISIBLE : View.GONE); progress.setProgress(0);
        if (active) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override public void onBackPressed() {
        if (!busy) { super.onBackPressed(); return; }
        new MaterialAlertDialogBuilder(materialContext).setTitle("正在导出")
                .setMessage("要取消当前导出吗？")
                .setNegativeButton("继续导出", null)
                .setPositiveButton("取消导出", (d, w) -> { cancelled.set(true); cancel.setEnabled(false); status.setText("正在取消…"); }).show();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("package", pendingPackage); state.putLong("version", pendingVersion); state.putLong("updated", pendingUpdated);
        state.putString("search", search.getText().toString()); state.putBoolean("system", includeSystem.isChecked()); state.putBoolean("exporting", busy);
    }
    @Override protected void onDestroy() { cancelled.set(true); worker.shutdownNow(); super.onDestroy(); }
    private void showError(String message) { new MaterialAlertDialogBuilder(materialContext).setTitle("简应用").setMessage(message).setPositiveButton("知道了", null).show(); }
    private static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(Locale.CHINA, "%.2f GB", bytes / 1073741824.0);
        if (bytes >= 1024 * 1024) return String.format(Locale.CHINA, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.CHINA, "%.1f KB", bytes / 1024.0);
    }
    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(sp); view.setTextColor(color);
        if (bold) view.setTypeface(null, 1); return view;
    }
    private TextView action(String title,Runnable run){
        MaterialButton button=new MaterialButton(materialContext,null,androidx.appcompat.R.attr.borderlessButtonStyle);
        button.setText(title);button.setMinimumHeight(dp(48));button.setMinWidth(dp(48));
        button.setOnClickListener(v->run.run());return button;
    }
    private void add(LinearLayout parent, View view, int gap) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(gap); parent.addView(view, p); }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class AppAdapter extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Object getItem(int position) { return visible.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View recycled, ViewGroup parent) {
            Row row;
            LinearLayout card;
            if (recycled == null) {
                card = new LinearLayout(ExportApkActivity.this); card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(4), dp(10), dp(4), dp(10)); card.setMinimumHeight(dp(48));
                row = new Row(); row.icon = new ImageView(ExportApkActivity.this); card.addView(row.icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                LinearLayout details = new LinearLayout(ExportApkActivity.this); details.setOrientation(LinearLayout.VERTICAL); details.setPadding(dp(13), 0, 0, 0);
                card.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
                row.name = text("", 16, WHITE, true); row.name.setMaxLines(2); row.name.setEllipsize(TextUtils.TruncateAt.END); details.addView(row.name);
                row.pkg = text("", 11, MUTED, false); row.pkg.setSingleLine(true); row.pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE); add(details, row.pkg, 4);
                row.detail = text("", 12, MUTED, false); add(details, row.detail, 5);
                card.addView(AppIcons.image(ExportApkActivity.this,"save",BLUE,24),new LinearLayout.LayoutParams(dp(32),dp(32)));card.setTag(row);
            } else { card = (LinearLayout)recycled; row = (Row)card.getTag(); }
            ApkExporter.Snapshot app = visible.get(position);
            row.name.setText(app.label); row.pkg.setText(app.packageName);
            row.detail.setText(app.version + " · " + size(app.totalBytes) + (app.split() ? " · APKS / " + app.paths.length + " 个文件" : " · APK"));
            try { row.icon.setImageDrawable(getPackageManager().getApplicationIcon(app.packageName)); }
            catch (PackageManager.NameNotFoundException e) { row.icon.setImageDrawable(getPackageManager().getDefaultActivityIcon()); }
            return card;
        }
    }
    private static final class Row { ImageView icon; TextView name, pkg, detail; }
}

