package com.simpleplayer.app;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import androidx.documentfile.provider.DocumentFile;
import com.google.android.material.button.MaterialButton;
import cn.jianapp.AppIcons;
import cn.jianapp.JianV3;
import cn.jianui.JianUi;
import java.util.*;
import java.util.concurrent.*;

public class FolderActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Uri mediaUri, initialDocument, treeUri;
    private DocumentFile current, movingFile;
    private final ArrayDeque<DocumentFile> parents = new ArrayDeque<>();
    private TextView path, status;
    private Button authorize, up;
    private ListView list;
    private boolean busy;
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size) {
        TextView text = JianUi.text(this,value,size);
        text.setTextColor(JianV3.TEXT);
        return text;
    }
    private Button button(String value) {
        MaterialButton v = new MaterialButton(this); v.setText(value); v.setAllCaps(false); v.setTextSize(14);
        v.setMinHeight(dp(JianUi.TOUCH_TARGET));v.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        v.setPadding(dp(12),dp(10),dp(12),dp(10));PlayerChrome.styleButton(v,false); return v;
    }
    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        mediaUri = state != null ? Uri.parse(state.getString("mediaUri", "")) : getIntent().getData();
        LinearLayout shell=PlayerChrome.root(this);
        shell.addView(PlayerChrome.toolbar(this,"文件夹管理",this::onBackPressed));
        LinearLayout root=JianUi.content(this);
        shell.addView(root,new LinearLayout.LayoutParams(-1,0,1));
        path = text("视频已暂停", 16); path.setPadding(dp(8), dp(12), dp(8), dp(12)); root.addView(path);
        up = button("上一级"); up.setEnabled(false);
        up.setOnClickListener(v -> { if (!busy && !parents.isEmpty()) { current = parents.pop(); load(); } });
        authorize = button("授权所在文件夹");
        authorize.setOnClickListener(v -> chooseFolder(50));
        JianUi.row(this,root,up,authorize);
        status = text("首次使用需授权文件夹，才能重命名或移动其中的文件。", 14);
        status.setTextColor(JianV3.MUTED);
        status.setPadding(dp(8), dp(8), dp(8), dp(12)); root.addView(status);
        list = new ListView(this);
        list.setDivider(new ColorDrawable(JianV3.DIVIDER));
        list.setDividerHeight(dp(1));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(shell);
        if (mediaUri == null) { showStatus("无法确定文件来源，请选择文件夹。", JianUi.ERROR); return; }
        worker.execute(() -> {
            initialDocument = FolderNavigator.initialDocument(this, mediaUri);
            Uri foundTree = null; DocumentFile foundFolder = null;
            for (UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
                if (!permission.isReadPermission() || !permission.isWritePermission()) continue;
                try {
                    DocumentFile candidate = locateParent(permission.getUri(), initialDocument);
                    if (candidate != null && candidate.exists()) { foundTree = permission.getUri(); foundFolder = candidate; break; }
                } catch (RuntimeException ignored) {}
            }
            Uri chosen = foundTree; DocumentFile folder = foundFolder;
            handler.post(() -> {
                if (isDestroyed()) return;
                if (folder != null) { treeUri = chosen; current = folder; load(); }
                else showStatus("请选择视频所在的文件夹授权。", JianUi.WARNING);
            });
        });
    }
    private DocumentFile locateParent(Uri tree, Uri source) {
        if (source == null || (tree.getPathSegments().isEmpty() || !"tree".equals(tree.getPathSegments().get(0))) || !Objects.equals(tree.getAuthority(), source.getAuthority())) return null;
        String rootId = DocumentsContract.getTreeDocumentId(tree), sourceId = DocumentsContract.getDocumentId(source);
        if ("com.android.externalstorage.documents".equals(tree.getAuthority())) {
            int slash = sourceId.lastIndexOf('/');
            String parentId = slash >= 0 ? sourceId.substring(0, slash) : sourceId.substring(0, sourceId.indexOf(':') + 1);
            boolean inside = parentId.equals(rootId) || parentId.startsWith(rootId.endsWith(":") ? rootId : rootId + "/");
            if (!inside) return null;
            return DocumentFile.fromSingleUri(this, DocumentsContract.buildDocumentUriUsingTree(tree, parentId));
        }
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                DocumentsContract.Path path = DocumentsContract.findDocumentPath(getContentResolver(),
                        DocumentsContract.buildDocumentUriUsingTree(tree, sourceId));
                if (path != null && path.getPath().contains(rootId) && path.getPath().size() >= 2) {
                    String parentId = path.getPath().get(path.getPath().size()-2);
                    return DocumentFile.fromSingleUri(this, DocumentsContract.buildDocumentUriUsingTree(tree, parentId));
                }
            } catch (Exception ignored) {}
        }
        return null;
    }
    private void chooseFolder(int request) {
        if (busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= 26 && initialDocument != null && request == 50)
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialDocument);
        try { startActivityForResult(intent, request); }
        catch (ActivityNotFoundException e) { message("未找到支持文件夹授权的系统文件浏览器。"); }
    }
    private void load() {
        if (current == null) return;
        setBusy(true, "正在读取文件夹…");
        DocumentFile folder = current;
        worker.execute(() -> {
            try {
                ArrayList<DocumentFile> files = new ArrayList<>();
                String id = DocumentsContract.getDocumentId(folder.getUri());
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, id);
                try (android.database.Cursor cursor = getContentResolver().query(children,
                        new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
                    if (cursor == null) throw new IllegalStateException("无法读取目录，请重新授权。");
                    while (cursor.moveToNext()) files.add(DocumentFile.fromSingleUri(this,
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0))));
                }
                Collections.sort(files, (a,b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1)
                        : String.valueOf(a.getName()).compareToIgnoreCase(String.valueOf(b.getName())));
                String name = folder.getName();
                handler.post(() -> {
                    if (isDestroyed()) return;
                    path.setText("文件夹：" + (name == null ? "已授权目录" : name));
                    setBusy(false, files.isEmpty() ? "文件夹为空" : "");
                    authorize.setText("更换文件夹");
                    list.setAdapter(new ArrayAdapter<DocumentFile>(this, android.R.layout.simple_list_item_1, files) {
                        @Override public View getView(int p, View recycled, android.view.ViewGroup parent) {
                            DocumentFile item = getItem(p);
                            LinearLayout row = new LinearLayout(FolderActivity.this); row.setGravity(Gravity.CENTER_VERTICAL);
                            row.setMinimumHeight(dp(56));
                            Button label = new Button(FolderActivity.this);
                            label.setText(item.getName());
                            label.setTextSize(15);
                            label.setAllCaps(false);
                            JianUi.styleHeaderAction(FolderActivity.this, label);
                            label.setTextColor(JianV3.TEXT);
                            label.setCompoundDrawableTintList(ColorStateList.valueOf(JianV3.ICON));
                            label.setCompoundDrawablesRelative(AppIcons.drawable(FolderActivity.this,
                                    item.isDirectory()?"folder":"file",JianV3.ICON),null,null,null);
                            label.setCompoundDrawablePadding(dp(12));
                            label.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
                            label.setMinHeight(dp(48));label.setGravity(Gravity.CENTER_VERTICAL);
                            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
                            label.setOnClickListener(v -> open(item));
                            ImageButton options = AppIcons.button(FolderActivity.this,"more","文件操作：" + item.getName(),()->{});
                            options.setImageDrawable(AppIcons.drawable(FolderActivity.this,"more",JianV3.ICON));
                            row.addView(options, new LinearLayout.LayoutParams(dp(48), dp(48)));
                            options.setVisibility(item.isDirectory() ? View.INVISIBLE : View.VISIBLE);
                            options.setOnClickListener(v -> operations(item, options));
                            return row;
                        }
                    });
                });
            } catch (Exception e) { handler.post(() -> setBusy(false, "无法读取文件夹，请重新授权。", JianUi.ERROR)); }
        });
    }
    private void open(DocumentFile item) {
        if (busy) return;
        if (item.isDirectory()) { parents.push(current); current = item; load(); return; }
        String type = item.getType();
        if (type != null && (type.startsWith("video/") || type.startsWith("audio/") || type.equals("application/ogg"))) {
            setResult(RESULT_OK, new Intent().setData(item.getUri()).putExtra("playNow", true)); finish();
        } else message("此文件不是可识别的音视频，可以通过右侧菜单重命名或移动。");
    }
    private void operations(DocumentFile item, View anchor) {
        if (busy) return;
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0,1,0,"重命名");
        if (!item.isDirectory()) popup.getMenu().add(0,2,1,"移动到…");
        popup.setOnMenuItemClickListener(option -> {
            if (option.getItemId() == 1) rename(item);
            else { movingFile = item; chooseFolder(51); }
            return true;
        }); popup.show();
    }
    private void rename(DocumentFile item) {
        EditText name = JianUi.input(this,"文件名"); name.setSingleLine(true); name.setText(item.getName());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("重命名").setView(name)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String next = name.getText().toString().trim();
            if (next.isEmpty() || next.contains("/") || next.indexOf(92) >= 0 || next.equals(".") || next.equals("..")) {
                name.setError("请输入有效文件名"); return;
            }
            if (next.equals(item.getName())) { dialog.dismiss(); return; }
            dialog.dismiss(); setBusy(true, "正在重命名…");
            worker.execute(() -> {
                try {
                    if (FileOperations.nameExists(this, current.getUri(), next)) throw new IllegalStateException("已有同名文件，不会覆盖。");
                    Uri old = item.getUri();
                    Uri renamed = FileOperations.rename(this, item, next);
                    handler.post(() -> { updateOriginal(old, renamed); setBusy(false, "已重命名"); load(); });
                } catch (Exception e) { handler.post(() -> { setBusy(false, "重命名失败", JianUi.ERROR); message(e.getMessage()); }); }
            });
        })); dialog.show();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != 50 && request != 51) || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri selected = data.getData();
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags != (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
            message("此目录未授予读写权限，请重新选择。"); return;
        }
        try { getContentResolver().takePersistableUriPermission(selected, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
        catch (SecurityException e) { message("未取得持久访问权限，请重新选择目录。"); return; }
        if ((flags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0) { message("此目录只允许读取，请选择允许写入的目录。"); return; }
        if (request == 50) {
            treeUri = selected; parents.clear();
            current = DocumentFile.fromTreeUri(this, selected);
            setBusy(true, "正在定位文件夹…");
            worker.execute(() -> {
                DocumentFile exact = null;
                try { exact = locateParent(selected, initialDocument); } catch (RuntimeException ignored) {}
                DocumentFile located = exact;
                handler.post(() -> { if (located != null) current = located; setBusy(false, ""); load(); });
            });
        } else if (movingFile != null) {
            DocumentFile source = movingFile; movingFile = null;
            DocumentFile destination = DocumentFile.fromTreeUri(this, selected);
            new AlertDialog.Builder(this).setTitle("移动文件")
                    .setMessage("将“" + source.getName() + "”移动到“" + destination.getName() + "”？")
                    .setNegativeButton("取消", null).setPositiveButton("移动", (d,w) -> move(source, destination)).show();
        }
    }
    private void move(DocumentFile source, DocumentFile destination) {
        setBusy(true, "正在移动，请稍候…");
        DocumentFile parent = current;
        worker.execute(() -> {
            try {
                Uri old = source.getUri();
                FileOperations.MoveResult result = FileOperations.move(this, source, parent, destination);
                handler.post(() -> {
                    if (result.originalRemoved) updateOriginal(old, result.uri);
                    setBusy(false, ""); load();
                    message(result.originalRemoved ? "文件已移动。" : "目标文件已复制并校验，但原文件无法删除。两份文件均已保留。");
                });
            } catch (Exception e) { handler.post(() -> { setBusy(false, "移动未完成"); message(e.getMessage()); load(); }); }
        });
    }
    private void updateOriginal(Uri old, Uri updated) {
        Uri original = initialDocument != null ? initialDocument : mediaUri;
        try {
            if (Objects.equals(old.getAuthority(), original.getAuthority())
                    && DocumentsContract.getDocumentId(old).equals(DocumentsContract.getDocumentId(original))) {
                mediaUri = updated; initialDocument = updated;
                setResult(RESULT_OK, new Intent().setData(updated).putExtra("playNow", false));
            }
        } catch (RuntimeException ignored) {}
    }
    private void setBusy(boolean value, String message) {
        setBusy(value, message, value ? JianUi.WARNING : JianV3.MUTED);
    }
    private void setBusy(boolean value, String message, int tone) {
        if (isDestroyed()) return;
        busy = value; authorize.setEnabled(!value); list.setEnabled(!value);
        up.setEnabled(!value && !parents.isEmpty());
        showStatus(message, tone);
    }
    private void showStatus(String message, int tone) {
        status.setTextColor(tone);
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private void message(String value) {
        if (!isDestroyed()) new AlertDialog.Builder(this).setMessage(value == null ? "文件操作失败，请检查授权。" : value)
                .setPositiveButton("知道了", null).show();
    }
    @Override public void onBackPressed() {
        if (busy) { Toast.makeText(this, "正在处理文件，请稍候。", Toast.LENGTH_SHORT).show(); return; }
        if (!parents.isEmpty()) { current = parents.pop(); load(); } else super.onBackPressed();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        if (mediaUri != null) state.putString("mediaUri", mediaUri.toString());
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }
}




