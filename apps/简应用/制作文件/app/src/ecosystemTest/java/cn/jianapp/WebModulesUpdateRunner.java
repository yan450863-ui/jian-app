package cn.jianapp;

import android.app.*;
import android.content.*;
import android.graphics.Rect;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** One focused real-device pass over signed install, offline runtime and update prompts. */
public final class WebModulesUpdateRunner extends Instrumentation {
    private final StringBuilder log = new StringBuilder();
    private Context host;
    private String id;
    private int checks;
    private boolean previousLink;
    private Activity home;
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        boolean passed = false;
        try {
            host = getTargetContext();
            previousLink = MultiAppLinks.enabled(host);
            id = "user.fixture_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            MultiAppLinks.setEnabled(host, false);
            check("link_disabled".equals(request("status", null, null, false).getString("code")), "disabled link rejects new module calls");
            MultiAppLinks.setEnabled(host, true);
            Bundle status = request("status", null, null, false);
            check("ok".equals(status.getString("code")) && status.getInt("schemaVersion") == 2
                    && status.getInt("callerUid") != android.os.Process.myUid(), "real separate signed caller reaches schema 2 provider");
            boolean denied = false;
            try { getContext().getContentResolver().call(Uri.parse("content://cn.jianapp.offline.webmodules"), "status", null, null); }
            catch (SecurityException expected) { denied = true; }
            check(denied, "another same-signed package cannot impersonate SugarDot");
            check("invalid_module".equals(request("save", "{\"schema\":1}", 0, false).getString("code")), "legacy definition rejected");
            PersonalModule first = module(id, 1, "版本一", false);
            Bundle saved = request("save", first.json(), 0, false);
            check("ok".equals(saved.getString("code")) && id.equals(saved.getString("id")) && saved.getInt("version") == 1, "signed module installation returns matching receipt");
            check("already_saved".equals(request("save", first.json(), 0, false).getString("code")), "identical retry is idempotent");
            check("version_conflict".equals(request("save", module(id, 1, "冲突", false).json(), 0, false).getString("code")), "stale version cannot overwrite installed program");
            Bundle read = request("read", id, null, false);
            check(first.json().equals(read.getString("definition")), "read returns exact saved program");
            request("open", id, null, true);
            awaitText("版本一");
            check(text().contains("库存数量：0"), "signed pending intent opens real isolated WebView program");
            tap("加一"); awaitText("库存数量：1");
            check(true, "JavaScript action updates real localStorage");
            back();
            request("open", id, null, true); awaitText("库存数量：1");
            check(true, "closing and reopening keeps module data");
            back();
            String secondId = id + "b";
            try {
                request("save", module(secondId, 1, "第二个模块", false).json(), 0, false);
                request("open", secondId, null, true); awaitText("第二个模块");
                check(text().contains("库存数量：0"), "different module origin does not share localStorage");
                back();
            } finally { PersonalModuleStore store = new PersonalModuleStore(host); if (store.get(secondId) != null) store.remove(secondId, 1); }
            check("ok".equals(request("save", module(id, 2, "版本二", false).json(), 1, false).getString("code")), "exact-version program update accepted");
            request("open", id, null, true); awaitText("版本二");
            check(text().contains("库存数量：1"), "program update preserves existing data");
            back();
            PersonalModuleStore store = new PersonalModuleStore(host);
            store.rollback(id, 2);
            check(store.get(id).version == 3, "rollback creates monotonic version");
            request("open", id, null, true); awaitText("版本一");
            check(text().contains("库存数量：1"), "rollback restores program while retaining data");
            back();
            request("save", module(id, 4, "错误程序", true).json(), 3, false);
            request("open", id, null, true); awaitText("程序运行出错，可返回恢复上一版");
            check(true, "script failure is visible with recovery action");
            back();
            store.remove(id, 4);
            check(!store.ids().contains(id) && "not_found".equals(request("read", id, null, false).getString("code")), "remove frees module slot and read reports missing");
            request("save", first.json(), 0, false);
            request("open", id, null, true); awaitText("库存数量：1");
            check(true, "reinstall of same ID retains local data");
            back();
            MultiAppLinks.setEnabled(host, false);
            runOnMainSync(() -> host.startActivity(PersonalModuleRunActivity.intent(host, first, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            awaitText("多应用联通已关闭");
            check(true, "already-running module process observes revoked linking");
            back();
            MultiAppLinks.setEnabled(host, true);
            prompt();
            passed = true;
        } catch (Throwable error) { log.append("FAIL ").append(android.util.Log.getStackTraceString(error)); }
        finally {
            try {
                if (id != null) { PersonalModuleStore store = new PersonalModuleStore(host); PersonalModule module = store.get(id); if (module != null) store.remove(id, module.version); }
                if (host != null) MultiAppLinks.setEnabled(host, previousLink);
                if (home != null) runOnMainSync(home::finish);
            } catch (Exception cleanup) { passed = false; log.append("FAIL cleanup ").append(cleanup); }
            Bundle reply = new Bundle(); reply.putString("stream", log + "CHECKS " + checks + "\n");
            finish(passed ? Activity.RESULT_OK : Activity.RESULT_CANCELED, reply);
        }
    }

    private PersonalModule module(String moduleId, int version, String label, boolean broken) throws Exception {
        String js = broken ? "throw new Error('synthetic fixture');" :
                "let n=Number(localStorage.getItem('count')||0);const p=document.getElementById('count');"
                + "function render(){p.textContent='库存数量：'+n;}render();document.getElementById('add').addEventListener('click',()=>{n++;localStorage.setItem('count',String(n));render();});";
        return PersonalModule.parse(new JSONObject().put("schema", 2).put("id", moduleId).put("name", "模块验收").put("version", version)
                .put("html", "<p>" + label + "</p><p id='count'></p><button id='add'>加一</button>")
                .put("css", "body{font:20px sans-serif;padding:20px}button{min-height:48px;padding:12px}").put("js", js)
                .toString().getBytes(StandardCharsets.UTF_8));
    }
    private Bundle request(String method, String arg, Integer expected, boolean launch) throws Exception {
        BlockingQueue<Bundle> replies = new LinkedBlockingQueue<>();
        ResultReceiver receiver = new ResultReceiver(new Handler(Looper.getMainLooper())) { protected void onReceiveResult(int code, Bundle value) { replies.offer(value); } };
        Parcel parcel = Parcel.obtain(); ResultReceiver remote;
        try { receiver.writeToParcel(parcel, 0); parcel.setDataPosition(0); remote = ResultReceiver.CREATOR.createFromParcel(parcel); }
        finally { parcel.recycle(); }
        Intent intent = new Intent().setClassName("io.github.jackwener.dsh.linux.standalone", "cn.jianapp.moduleprobe.ProbeActivity")
                .setData(Uri.parse("jian-module-probe://request/" + UUID.randomUUID()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("method", method).putExtra("arg", arg)
                .putExtra("launch", launch).putExtra("callback", remote);
        if (expected != null) intent.putExtra("expected", expected);
        runOnMainSync(() -> host.startActivity(intent));
        Bundle reply = replies.poll(12, TimeUnit.SECONDS);
        if (reply == null) throw new AssertionError("No signed caller receipt for " + method);
        return reply;
    }
    private void prompt() throws Exception {
        home = startActivitySync(new Intent(host, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        awaitText("简应用");
        awaitFocus(home);
        SharedPreferences prefs = host.getSharedPreferences("app-update-prompt", 0);
        Map<String, ?> previous = new HashMap<>(prefs.getAll());
        try {
            prefs.edit().clear().commit();
            long next = AppUpdater.installedCode(host) + 1;
            AppUpdateFeed latest = AppUpdateFeed.parse(new JSONObject().put("schema", 1).put("versionCode", next).put("versionName", "99.0")
                    .put("tag", "app-v99.0").put("apk", new JSONObject().put("size", 1).put("sha256", "0".repeat(64))).toString());
            Method show = AppUpdatePrompt.class.getDeclaredMethod("show", Activity.class, AppUpdateFeed.class); show.setAccessible(true);
            runOnMainSync(() -> { try { show.invoke(null, home, latest); } catch (Exception e) { throw new RuntimeException(e); } });
            awaitText("发现新版本 99.0");
            check(text().contains("GitHub") && text().contains("更新") && text().contains("稍后"), "new-version prompt offers update, GitHub and defer");
            tap("稍后");
            awaitFocus(home);
            runOnMainSync(() -> { try { show.invoke(null, home, latest); } catch (Exception e) { throw new RuntimeException(e); } });
            check(!text().contains("发现新版本 99.0"), "same version is not repeatedly shown on focus return");
            Activity page = startActivitySync(new Intent(host, AppUpdateActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            awaitText("GitHub 更新地址"); check(true, "manual update page exposes actual GitHub release link");
            runOnMainSync(page::finish);
        } finally {
            SharedPreferences.Editor restore = prefs.edit().clear();
            for (Map.Entry<String, ?> entry : previous.entrySet()) if (entry.getValue() instanceof Long) restore.putLong(entry.getKey(), (Long)entry.getValue());
            restore.commit();
        }
    }
    private String text() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        StringBuilder value = new StringBuilder();
        if (root != null) { append(root, value); root.recycle(); }
        return value.toString();
    }
    private void append(AccessibilityNodeInfo node, StringBuilder value) {
        if (node.getText() != null) value.append(node.getText()).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) { AccessibilityNodeInfo child = node.getChild(i); if (child != null) { append(child, value); child.recycle(); } }
    }
    private void awaitText(String expected) {
        long end = SystemClock.elapsedRealtime() + 12_000;
        while (SystemClock.elapsedRealtime() < end) { if (text().contains(expected)) return; SystemClock.sleep(150); }
        throw new AssertionError("Expected " + expected + "; actual: " + text());
    }
    private void awaitFocus(Activity page) {
        long end = SystemClock.elapsedRealtime() + 12_000;
        java.util.concurrent.atomic.AtomicBoolean focused = new java.util.concurrent.atomic.AtomicBoolean();
        while (SystemClock.elapsedRealtime() < end) {
            runOnMainSync(() -> focused.set(page.hasWindowFocus()));
            if (focused.get()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Page did not gain foreground focus");
    }
    private void tap(String expected) {
        long end = SystemClock.elapsedRealtime() + 12_000;
        while (SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root == null) { SystemClock.sleep(150); continue; }
            try {
            Rect rect = bounds(root, expected);
            if (rect != null) {
                long time = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(time, time, 0, rect.centerX(), rect.centerY(), 0), up = MotionEvent.obtain(time, time + 60, 1, rect.centerX(), rect.centerY(), 0);
                down.setSource(InputDevice.SOURCE_TOUCHSCREEN); up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try { getUiAutomation().injectInputEvent(down, true); getUiAutomation().injectInputEvent(up, true); }
                finally { down.recycle(); up.recycle(); }
                SystemClock.sleep(250); return;
            }
            } finally { root.recycle(); }
            SystemClock.sleep(150);
        }
        throw new AssertionError("Missing button: " + expected + "; actual: " + text());
    }
    private Rect bounds(AccessibilityNodeInfo node, String expected) {
        if (expected.equals(String.valueOf(node.getText()).trim()) || expected.equals(String.valueOf(node.getContentDescription()).trim())) {
            Rect rect = new Rect(); node.getBoundsInScreen(rect);
            if (node.isVisibleToUser() && !rect.isEmpty()) return rect;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { Rect rect = bounds(child, expected); if (rect != null) return rect; }
            finally { child.recycle(); }
        }
        return null;
    }
    private void back() { getUiAutomation().performGlobalAction(1); SystemClock.sleep(250); }
    private void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); checks++; log.append("PASS ").append(message).append('\n'); }
}
