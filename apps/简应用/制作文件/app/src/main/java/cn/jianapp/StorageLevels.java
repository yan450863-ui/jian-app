package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Local file-manager preference; the preference itself conveys no OS permission. */
final class StorageLevels {
    static final int FOLDER = 0, PUBLIC = 1, ROOT = 2;
    static int mode(Context c) { return c.getSharedPreferences("file_access", 0).getInt("level", IncomingSourceAccess.allFiles() ? PUBLIC : FOLDER); }
    static boolean preferPhone(Context c) { return mode(c) == PUBLIC && IncomingSourceAccess.allFiles(); }
    static void set(Context c, int level) { c.getSharedPreferences("file_access", 0).edit().putInt("level", level).apply(); }
    static void choose(Activity a) {
        var theme = new ContextThemeWrapper(a, cn.jianapp.common.R.style.Theme_JianHostMaterial);
        String all = IncomingSourceAccess.allFiles() ? "已授权" : Build.VERSION.SDK_INT < 30 ? "需 Android 11+" : "待系统授权";
        new MaterialAlertDialogBuilder(theme).setTitle("文件管理权限等级")
                .setSingleChoiceItems(new String[]{"标准 · 已授权文件夹", "手机存储 · " + all, "系统根目录 / · 需 Root，只读"}, mode(a), (d, i) -> {
                    d.dismiss();
                    if (i == FOLDER) { set(a, FOLDER); Toast.makeText(a, "文件管理器已切回授权文件夹", Toast.LENGTH_SHORT).show(); }
                    else if (i == PUBLIC) {
                        if (Build.VERSION.SDK_INT < 30) { ToolUi.error(a, "此系统没有“所有文件访问权限”开关，请使用文件夹授权。"); return; }
                        if (IncomingSourceAccess.allFiles()) { set(a, PUBLIC); if (a instanceof FileManagerActivity fm) fm.showPhone(); else FileManagerActivity.open(a); return; }
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", a.getPackageName(), null)));
                            set(a, PUBLIC);
                        } catch (RuntimeException unavailable) { ToolUi.error(a, "请在系统设置的特殊应用权限中开启“所有文件访问权限”。"); }
                    } else open(a, ROOT);
                }).show();
    }
    static void open(Activity a, int level) {
        if (level == PUBLIC && !IncomingSourceAccess.allFiles()) { choose(a); return; }
        a.startActivity(new Intent(a, DeviceDirectoryActivity.class).putExtra("level", level));
    }
}
