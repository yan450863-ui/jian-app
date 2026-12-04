package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.DocumentsContract.Document;
import android.view.*;
import android.widget.*;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

/** Private, user-driven directory view. Privileged file contents never leave this screen. */
public final class DeviceDirectoryActivity extends Activity {
    private record Item(String name, char type) { }
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final File base = new File("/");
    private File current;
    private static final int REQUEST_SHIZUKU = 791;
    private int accessMode;
    private boolean busy, requesting, adbPermissionRequested, resumed;
    private TextView path, status;
    private ListView list;
    private TextView access;
    private TextView unavailable;
    private List<Item> entries = Collections.emptyList();
    private final Shizuku.OnBinderReceivedListener adbConnected = () -> {
        if (resumed) refreshAdb();
    };
    private final Shizuku.OnBinderDeadListener adbDisconnected = () -> {
        requesting = false;
        if (resumed && !busy) refreshAdb();
    };
    private final Shizuku.OnRequestPermissionResultListener answered = (request, result) -> {
        if (request != REQUEST_SHIZUKU) return;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            requesting = false;
            if (accessMode == StorageLevels.ADB) refreshAdb();
            else if (result == PackageManager.PERMISSION_GRANTED) load(current);
            else { accessMode = StorageLevels.FOLDER; load(current); Toast.makeText(this, "Shizuku 未授权", Toast.LENGTH_SHORT).show(); }
        });
    };

    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state); ToolUi.window(this);
        accessMode = state == null ? getIntent().getIntExtra("systemAccess", StorageLevels.ADB) : state.getInt("systemAccess");
        adbPermissionRequested = state != null && state.getBoolean("adbPermissionRequested");
        if (accessMode == StorageLevels.PUBLIC) accessMode = StorageLevels.FOLDER;
        current = state == null ? base : new File(state.getString("directory", base.getPath()));
        LinearLayout page = new LinearLayout(this); page.setOrientation(1); page.setBackgroundColor(ToolUi.BG);
        if (Build.VERSION.SDK_INT >= 35) page.setOnApplyWindowInsetsListener((v, insets) -> {
            var b = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom); return insets;
        });
        MaterialToolbar bar = new MaterialToolbar(this);
        bar.setTitle(accessMode == StorageLevels.ADB ? "系统根目录 · ADB 只读" : "系统根目录 · 只读");
        bar.setNavigationIcon(cn.jianapp.common.R.drawable.ic_ui_back); bar.setNavigationContentDescription("返回上一级");
        bar.setNavigationOnClickListener(v -> onBackPressed()); page.addView(bar, -1, -2);
        path = ToolUi.text(this, "", 15); path.setTextIsSelectable(true); path.setPadding(dp(16), dp(8), dp(16), dp(8)); page.addView(path, -1, -2);
        access = ToolUi.button(this, accessMode == StorageLevels.ADB ? "手机存储与授权目录" : "目录访问方式",
                () -> { if (accessMode == StorageLevels.ADB) FileManagerActivity.openFolders(this); else chooseAccess(); });
        page.addView(access, -1, -2);
        status = ToolUi.text(this, "", 15); status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); page.addView(status, -1, -2);
        FrameLayout body = new FrameLayout(this); page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new ListView(this); body.addView(list, -1, -1);
        unavailable = ToolUi.button(this, "在系统文件夹打开", () -> {
            if (accessMode == StorageLevels.ADB && !StorageShizuku.authorized(true))
                startActivity(new Intent(this, WirelessAdbActivity.class));
            else PhoneDirectories.openSystem(this, PhoneDirectories.hint(current));
        });
        body.addView(unavailable, new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER)); unavailable.setVisibility(View.GONE);
        list.setOnItemClickListener((p, v, position, id) -> { if (!busy && position < entries.size()) open(entries.get(position)); });
        setContentView(page);
        Shizuku.addRequestPermissionResultListener(answered);
        if (accessMode == StorageLevels.ADB) {
            Shizuku.addBinderReceivedListener(adbConnected);
            Shizuku.addBinderDeadListener(adbDisconnected);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!busy && !requesting) {
            if (accessMode == StorageLevels.ADB) refreshAdb();
            else if (accessMode == StorageLevels.SHIZUKU && !StorageShizuku.authorized()) selectAccess(accessMode);
            else load(current);
        }
    }
    @Override protected void onPause() { resumed = false; super.onPause(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("directory", current.getPath());
        state.putInt("systemAccess", accessMode);
        state.putBoolean("adbPermissionRequested", adbPermissionRequested);
    }
    @Override protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(answered);
        Shizuku.removeBinderReceivedListener(adbConnected);
        Shizuku.removeBinderDeadListener(adbDisconnected);
        worker.shutdownNow();
        super.onDestroy();
    }
    @Override public void onBackPressed() { if (busy || current.equals(base) || current.getParentFile() == null) super.onBackPressed(); else load(current.getParentFile()); }
    private int dp(int value) { return ToolUi.dp(this, value); }
    private void state(String message) { status.setText(message); status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE); }
    private static String label(String name) { return FileManagerStore.label(name); }

    private void refreshAdb() {
        if (busy || requesting) return;
        if (StorageShizuku.authorized(true)) { load(current); return; }
        if (resumed && !adbPermissionRequested && StorageShizuku.adbConnected()) {
            try {
                if (!Shizuku.shouldShowRequestPermissionRationale()) {
                    adbPermissionRequested = true;
                    requesting = true;
                    showAdbRequired("正在等待 Shizuku 授权…");
                    unavailable.setVisibility(View.GONE);
                    Shizuku.requestPermission(REQUEST_SHIZUKU);
                    return;
                }
            } catch (IllegalStateException | SecurityException unavailable) { requesting = false; }
        }
        showAdbRequired(StorageShizuku.adbConnected()
                ? "请在 Shizuku 中允许简应用访问系统根目录。"
                : "请先通过无线调试或电脑 ADB 启动 Shizuku。");
    }

    private void showAdbRequired(String message) {
        path.setText(label(current.getPath()));
        entries = Collections.emptyList();
        list.setAdapter(null);
        state(message);
        unavailable.setText("打开 ADB 授权设置");
        unavailable.setVisibility(View.VISIBLE);
    }

    private void chooseAccess() {
        if (busy || requesting) return;
        new MaterialAlertDialogBuilder(this).setTitle("目录访问方式")
                .setItems(new String[]{"标准浏览", "Shizuku 只读", "Root 只读"}, (dialog, index) ->
                        selectAccess(index == 0 ? StorageLevels.FOLDER : index == 1 ? StorageLevels.SHIZUKU : StorageLevels.ROOT))
                .show();
    }

    private void selectAccess(int mode) {
        accessMode = mode;
        if (mode != StorageLevels.SHIZUKU || StorageShizuku.authorized()) { load(current); return; }
        if (StorageShizuku.connected()) {
            try {
                if (!Shizuku.shouldShowRequestPermissionRationale()) {
                    requesting = true;
                    Shizuku.requestPermission(REQUEST_SHIZUKU);
                    return;
                }
            } catch (IllegalStateException | SecurityException unavailable) { requesting = false; }
        }
        accessMode = StorageLevels.FOLDER;
        load(current);
        new MaterialAlertDialogBuilder(this).setTitle("Shizuku 未就绪")
                .setMessage("请启动 Shizuku 13 或更高版本，并在应用管理中授权简应用。")
                .setPositiveButton("打开授权设置", (dialog, which) -> startActivity(new Intent(this, WirelessAdbActivity.class)))
                .setNegativeButton("返回", null).show();
    }

    private List<Item> readDir(File dir, int mode) throws IOException {
        List<Item> result = new ArrayList<>();
        if (mode == StorageLevels.ROOT) {
            byte[] raw = RootDirectoryReader.inspect(dir.getPath(), false);
            for (int start = 0, i = 0; i < raw.length; i++) if (raw[i] == 0) {
                if (i <= start + 1 || result.size() >= FileManagerStore.LIMIT) throw new IOException("目录内容过多或无法识别。");
                String name = new String(raw, start + 1, i - start - 1, StandardCharsets.UTF_8);
                if (!name.equals(".") && !name.equals("..") && name.indexOf('/') < 0)
                    result.add(new Item(name, (char)raw[start]));
                start = i + 1;
            }
        } else if (mode == StorageLevels.SHIZUKU || mode == StorageLevels.ADB) {
            for (String row : StorageShizuku.list(getApplicationContext(), dir, mode == StorageLevels.ADB))
                if (row.length() > 1) result.add(new Item(row.substring(1), row.charAt(0)));
        } else {
            for (var entry : PhoneDirectories.listSystem(dir).entries) {
                result.add(new Item(entry.name, Document.MIME_TYPE_DIR.equals(entry.mime) ? 'd'
                        : "application/octet-stream".equals(entry.mime) ? 'f' : 's'));
            }
        }
        result.sort(Comparator.comparing((Item i) -> i.type != 'd').thenComparing(Item::name, java.text.Collator.getInstance(Locale.CHINA)));
        return result;
    }
    private void load(File target) {
        unavailable.setVisibility(View.GONE);
        int mode = accessMode;
        access.setEnabled(false);
        if (mode != StorageLevels.ADB)
            access.setText(mode == StorageLevels.ROOT ? "访问方式 · Root" : mode == StorageLevels.SHIZUKU ? "访问方式 · Shizuku" : "访问方式 · 标准");
        busy = true; current = target; path.setText(label(target.getPath())); entries = Collections.emptyList(); list.setAdapter(null);
        state(mode == StorageLevels.ROOT ? "正在请求 Root 读取权限…" : mode == StorageLevels.ADB ? "正在通过 ADB 读取目录…" : "正在读取目录…");
        worker.execute(() -> {
            try {
                List<Item> found = readDir(target, mode);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false; access.setEnabled(true);
                    if (mode == StorageLevels.ADB && !StorageShizuku.authorized(true)) { refreshAdb(); return; }
                    if (mode == StorageLevels.ROOT || mode == StorageLevels.SHIZUKU) StorageLevels.set(this, mode);
                    entries = found;
                    list.setAdapter(new ArrayAdapter<Item>(this, android.R.layout.simple_list_item_1, entries) {
                        @Override public View getView(int pos, View view, ViewGroup parent) {
                            Item item = getItem(pos); TextView row = (TextView)super.getView(pos, view, parent);
                            row.setText(label(item.name)); row.setTextColor(ToolUi.TEXT); row.setMinHeight(dp(52));
                            row.setCompoundDrawablePadding(dp(12));
                            var icon = getDrawable(item.type == 'd' ? cn.jianapp.common.R.drawable.ic_m3_folder : cn.jianapp.common.R.drawable.ic_m3_description).mutate();
                            icon.setTint(item.type == 'd' ? JianV3.FILES_INK : ToolUi.MUTED); icon.setBounds(0,0,dp(24),dp(24));
                            row.setCompoundDrawablesRelative(icon,null,null,null);
                            row.setContentDescription((item.type == 'd' ? "文件夹：" : item.type == 'l' ? "符号链接：" : "文件：") + label(item.name)); return row;
                        }
                    }); state(found.isEmpty() ? "此目录为空" : "");
                });
            } catch (Exception failure) { fail(failure); }
        });
    }
    private void open(Item item) {
        File next = new File(current, item.name);
        if (item.type == 'd') { load(next); return; }
        if (item.type != 'f') { state("符号链接和特殊文件只显示名称。"); return; }
        if (accessMode != StorageLevels.ROOT) {
            state("当前访问方式只显示系统目录和文件名称。");
            return;
        }
        busy = true; state("正在读取预览…");
        worker.execute(() -> {
            try {
                byte[] bytes = RootDirectoryReader.inspect(next.getPath(), true);
                int length = Math.min(16384, bytes.length); String text = new String(bytes, 0, length, StandardCharsets.UTF_8);
                boolean binary = text.indexOf('\0') >= 0 || text.indexOf('\ufffd') >= 0;
                String preview = binary ? "此文件不是可预览的 UTF-8 文本。" : text.isEmpty() ? "空文件" : text + (bytes.length > length ? "\n…（仅显示前 16 KiB）" : "");
                runOnUiThread(() -> { if (isFinishing() || isDestroyed()) return; busy = false; state(""); new MaterialAlertDialogBuilder(this).setTitle(label(item.name)).setMessage(preview).setPositiveButton("关闭", null).show(); });
            } catch (Exception failure) { fail(failure); }
        });
    }
    private void fail(Exception e) {
        runOnUiThread(() -> { if (isFinishing() || isDestroyed()) return; busy = false; access.setEnabled(true);
            if (accessMode == StorageLevels.ADB && !StorageShizuku.authorized(true)) {
                refreshAdb();
                return;
            }
            unavailable.setText("在系统文件夹打开");
            unavailable.setVisibility(View.VISIBLE);
            state(e instanceof IOException && e.getMessage() != null ? "无法读取：" + label(e.getMessage()) : "无法访问此位置，请检查权限。"); });
    }
}
