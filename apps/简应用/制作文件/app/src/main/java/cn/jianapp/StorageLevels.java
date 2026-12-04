package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Local file-manager preference; the preference itself conveys no OS permission. */
final class StorageLevels {
    static final int FOLDER = 0, PUBLIC = 1, ROOT = 2, SHIZUKU = 3, ADB = 4;
    static final int REQUEST_PUBLIC = 704;
    static int mode(Context c) {
        int saved = c.getSharedPreferences("file_access", 0).getInt("level", IncomingSourceAccess.allFiles() ? PUBLIC : FOLDER);
        return saved == PUBLIC && !IncomingSourceAccess.allFiles() ? FOLDER : saved;
    }
    static boolean preferPhone(Context c) { return mode(c) == PUBLIC; }
    static void set(Context c, int level) { c.getSharedPreferences("file_access", 0).edit().putInt("level", level).apply(); }
    static void choose(Activity a) {
        var theme = new ContextThemeWrapper(a, cn.jianapp.common.R.style.Theme_JianHostMaterial);
        String all = IncomingSourceAccess.allFiles() ? "已授权" : Build.VERSION.SDK_INT < 30 ? "需 Android 11+" : "待系统授权";
        new MaterialAlertDialogBuilder(theme).setTitle("文件管理权限等级")
                .setSingleChoiceItems(new String[]{"标准 · 已授权文件夹", "手机存储 · " + all,
                        "Root · 浏览系统根目录（只读）", "Shizuku · 浏览系统目录（只读）"}, mode(a), (d, i) -> {
                    d.dismiss();
                    if (i == FOLDER) {
                        set(a, FOLDER);
                        if (a instanceof FileManagerActivity fm) fm.useFolderAccess();
                        Toast.makeText(a, "已切回授权文件夹", Toast.LENGTH_SHORT).show();
                    } else if (i == PUBLIC) openPhone(a);
                    else openSystem(a, i);
                }).show();
    }
    static void openPhone(Activity a) {
        if (IncomingSourceAccess.allFiles()) { publicResult(a); return; }
        if (Build.VERSION.SDK_INT < 30) { ToolUi.error(a, "此系统不提供所有文件访问权限，请使用文件夹授权。"); return; }
        try {
            a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.fromParts("package", a.getPackageName(), null)), REQUEST_PUBLIC);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            try { a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), REQUEST_PUBLIC); }
            catch (ActivityNotFoundException | SecurityException noSettings) { ToolUi.error(a, "请在系统设置的特殊应用权限中开启所有文件访问权限。"); }
        }
    }
    static void publicResult(Activity a) {
        if (!IncomingSourceAccess.allFiles()) {
            Toast.makeText(a, "未开启所有文件访问权限，权限等级未切换", Toast.LENGTH_SHORT).show();
            return;
        }
        set(a, PUBLIC);
        if (a instanceof FileManagerActivity fm) fm.showPhone();
        else FileManagerActivity.openPhone(a);
    }
    static void openSystem(Context context, int mode) {
        Intent intent = new Intent(context, DeviceDirectoryActivity.class).putExtra("systemAccess", mode);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }
}
