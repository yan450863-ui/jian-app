package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Private, user-driven directory view. Privileged file contents never leave this screen. */
public final class DeviceDirectoryActivity extends Activity {
    private record Item(String name, char type) { }
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private File base, current;
    private boolean root, busy;
    private TextView path, status;
    private ListView list;
    private View unavailable;
    private List<Item> entries = Collections.emptyList();

    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state); ToolUi.window(this);
        root = getIntent().getIntExtra("level", 0) == StorageLevels.ROOT;
        base = root ? new File("/") : Environment.getExternalStorageDirectory();
        current = state == null ? base : new File(state.getString("directory", base.getPath()));
        LinearLayout page = new LinearLayout(this); page.setOrientation(1); page.setBackgroundColor(ToolUi.BG);
        if (Build.VERSION.SDK_INT >= 35) page.setOnApplyWindowInsetsListener((v, insets) -> {
            var b = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom); return insets;
        });
        MaterialToolbar bar = new MaterialToolbar(this); bar.setTitle(root ? "系统根目录 · 只读" : "手机存储");
        bar.setNavigationIcon(cn.jianapp.common.R.drawable.ic_ui_back); bar.setNavigationContentDescription("返回上一级");
        bar.setNavigationOnClickListener(v -> onBackPressed()); page.addView(bar, -1, -2);
        path = ToolUi.text(this, "", 15); path.setTextIsSelectable(true); path.setPadding(dp(16), dp(8), dp(16), dp(8)); page.addView(path, -1, -2);
        status = ToolUi.text(this, "", 15); status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); page.addView(status, -1, -2);
        FrameLayout body = new FrameLayout(this); page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new ListView(this); body.addView(list, -1, -1);
        unavailable = ToolUi.button(this, "在系统文件夹打开", () -> PhoneDirectories.openSystem(this, PhoneDirectories.hint(current)));
        body.addView(unavailable, new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER)); unavailable.setVisibility(View.GONE);
        list.setOnItemClickListener((p, v, position, id) -> { if (!busy && position < entries.size()) open(entries.get(position)); });
        setContentView(page);
    }
    @Override protected void onResume() { super.onResume(); if (!busy) load(current); }
    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state); state.putString("directory", current.getPath()); }
    @Override protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
    @Override public void onBackPressed() { if (busy || current.equals(base) || current.getParentFile() == null) super.onBackPressed(); else load(current.getParentFile()); }
    private int dp(int value) { return ToolUi.dp(this, value); }
    private void state(String message) { status.setText(message); status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE); }
    private static String label(String name) { return FileManagerStore.label(name); }

    private File checkPublic(File requested) throws IOException {
        if (StorageLevels.mode(this) != StorageLevels.PUBLIC || !IncomingSourceAccess.allFiles()) throw new IOException("没有手机存储权限，请返回“文件管理权限等级”重新授权。");
        File dir = requested.getCanonicalFile(), first = base.getCanonicalFile();
        if (!dir.equals(first) && !dir.toPath().startsWith(first.toPath())) throw new IOException("此位置不在手机存储内。");
        return dir;
    }
    private List<Item> readDir(File dir) throws IOException {
        List<Item> result = new ArrayList<>();
        if (root) {
            byte[] raw = RootDirectoryReader.inspect(dir.getPath(), false);
            for (int start = 0, i = 0; i < raw.length; i++) if (raw[i] == 0) {
                if (i <= start + 1 || result.size() >= FileManagerStore.LIMIT) throw new IOException("目录内容过多或无法识别。");
                String name = new String(raw, start + 1, i - start - 1, StandardCharsets.UTF_8);
                if (!name.equals(".") && !name.equals("..") && name.indexOf('/') < 0)
                    result.add(new Item(name, (char)raw[start]));
                start = i + 1;
            }
        } else {
            try (var stream = Files.newDirectoryStream(checkPublic(dir).toPath())) {
                for (var child : stream) {
                    if (result.size() >= FileManagerStore.LIMIT) throw new IOException("目录超过 10,000 项，无法完整显示。");
                    File f = child.toFile(); result.add(new Item(f.getName(), Files.isSymbolicLink(child) ? 'l' : f.isDirectory() ? 'd' : f.isFile() ? 'f' : 's'));
                }
            }
        }
        result.sort(Comparator.comparing((Item i) -> i.type != 'd').thenComparing(Item::name, java.text.Collator.getInstance(Locale.CHINA)));
        return result;
    }
    private void load(File target) {
        unavailable.setVisibility(View.GONE);
        busy = true; current = target; path.setText(label(target.getPath())); entries = Collections.emptyList(); list.setAdapter(null);
        state(root ? "正在请求 Root 读取权限…" : "正在读取…");
        worker.execute(() -> {
            try {
                List<Item> found = readDir(target);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    busy = false; if (root) StorageLevels.set(this, StorageLevels.ROOT); entries = found;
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
        if (!root) {
            try {
                File publicFile = checkPublic(next);
                if (!PhoneDirectories.publicFile(publicFile)) { state("此文件不支持公共文件操作。"); unavailable.setVisibility(View.VISIBLE); return; }
                startActivity(new Intent(this, IncomingFileActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(publicFile)));
            } catch (Exception failure) { fail(failure); } return;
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
        runOnUiThread(() -> { if (isFinishing() || isDestroyed()) return; busy = false;
            unavailable.setVisibility(View.VISIBLE);
            state(e instanceof IOException && e.getMessage() != null ? "无法读取：" + label(e.getMessage()) : "无法访问此位置，请检查权限。"); });
    }
}
