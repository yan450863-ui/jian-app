package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;

/** Native library listing, separate from the WebView and its storage. */
public final class PersonalModulesActivity extends Activity {
    private PersonalModuleStore store;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new PersonalModuleStore(this);
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        LinearLayout page = ToolUi.page(this, "模块运行台");
        try {
            java.util.List<String> ids = store.ids();
            if (ids.isEmpty()) ToolUi.add(this, page, ToolUi.status(this, "暂无网页模块，请在 SugarDot 里制作并安装。"), 8);
            for (String id : ids) {
                PersonalModule module = store.get(id);
                if (module == null) continue;
                LinearLayout card = ToolUi.groupCard(this);
                ToolUi.add(this, card, ToolUi.text(this, module.name, 16), 0);
                ToolUi.add(this, card, ToolUi.subtitle(this, "v" + module.version), 4);
                ToolUi.add(this, card, ToolUi.primary(this, "打开", () ->
                        startActivity(PersonalModuleRunActivity.intent(this, module, false))), 8);
                if (store.canRollback(id)) ToolUi.add(this, card, ToolUi.button(this, "恢复上一版", () ->
                        new AlertDialog.Builder(this).setTitle("恢复上一版？")
                                .setMessage("只恢复模块程序，不会清空该模块的本地数据。")
                                .setNegativeButton("取消", null).setPositiveButton("恢复", (dialog, which) -> {
                                    try { store.rollback(id, module.version); render(); }
                                    catch (IOException failure) {
                                        android.widget.Toast.makeText(this, "未恢复，模块可能已更新。", android.widget.Toast.LENGTH_SHORT).show();
                                        render();
                                    }
                                }).show()), 8);
                ToolUi.add(this, card, ToolUi.button(this, "移除", () ->
                        new AlertDialog.Builder(this).setTitle("移除“" + module.name + "”？")
                                .setMessage("本地数据保留。")
                                .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> {
                                    try { store.remove(id, module.version); }
                                    catch (IOException failure) {
                                        android.widget.Toast.makeText(this, "未移除，请重试", android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                    render();
                                }).show()), 8);
                ToolUi.add(this, page, card, 8);
            }
        } catch (IOException failure) { ToolUi.add(this, page, ToolUi.status(this, "模块列表暂不可用"), 8); }
    }
}
