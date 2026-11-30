// SPDX-License-Identifier: Apache-2.0
package cn.jianui.example;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.jianui.JianIcons;
import cn.jianui.JianUi;

/** Copy into a caller module and register there if a visual component preview is wanted. */
public final class UiExampleActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout content = JianUi.page(this, "界面组件示例", this::finish,
                JianIcons.button(this, "help", "使用帮助", () -> JianUi.error(this,
                        "界面组件示例", "此页展示统一样式，不执行实际下载。")));

        TextView status = JianUi.status(this, "等待输入链接");
        JianUi.add(this, content, status, 0);
        EditText address = JianUi.input(this, "输入下载链接");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine(true);
        address.setId(View.generateViewId()); // A real screen should use a stable app resource ID.
        JianUi.add(this, content, address, 12);
        TextView start = JianUi.primary(this, "开始下载", () -> status.setText("示例：已接受任务"));
        TextView pause = JianUi.button(this, "暂停", () -> status.setText("示例：已暂停"));
        JianUi.row(this, content, start, pause);

        JianUi.section(this, content, "控件状态", "禁用与选中使用同一套配色。");
        TextView disabled = JianUi.button(this, "暂不可用", () -> {});
        disabled.setEnabled(false);
        TextView selected = JianUi.button(this, "已选择", () -> {});
        selected.setSelected(true);
        JianUi.row(this, content, disabled, selected);
        JianUi.add(this, content, JianUi.listRow(this, "file", "使用说明.txt",
                "点击查看示例提示", () -> JianUi.error(this, "文件查看", "此处由调用端打开文件。")), 12);
        JianUi.add(this, content, JianUi.emptyState(this, "download", "暂无下载任务",
                "输入链接或从浏览器发送下载任务。", null, null), 12);
        JianUi.add(this, content, JianUi.errorState(this, "无法打开文件",
                "访问权限已失效，请重新选择文件。", "重新选择",
                () -> status.setText("示例：由调用端打开系统文件选择器")), 12);
    }
}
