package com.simpleplayer.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.*;
import com.google.android.material.button.MaterialButton;
import cn.jianapp.AppIcons;
import cn.jianapp.JianV3;
import cn.jianapp.MaterialUi;
import cn.jianui.JianUi;
import java.util.ArrayList;
import java.util.List;

public final class MusicLibraryActivity extends Activity {
    private final ArrayList<MusicCatalog.Track> tracks=new ArrayList<>();
    private final ArrayList<Integer> matches=new ArrayList<>();
    private TextView status;
    private EditText search;
    private ListView list;
    private long requestId;
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private TextView label(String text,int size) {
        TextView label = JianUi.text(this,text,size);
        label.setTextColor(JianV3.TEXT);
        return label;
    }
    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        LinearLayout shell=PlayerChrome.root(this);
        shell.addView(PlayerChrome.toolbar(this,"本机音乐",this::finish));
        LinearLayout root=JianUi.content(this);
        shell.addView(root,new LinearLayout.LayoutParams(-1,0,1));
        MaterialButton global = MaterialUi.groupRow(this, AppIcons.resource("search"), "扫本机", this::ensurePermission);
        MaterialButton folder = MaterialUi.groupRow(this, AppIcons.resource("folder"), "扫文件夹", this::chooseFolder);
        for (MaterialButton action : new MaterialButton[]{global, folder}) {
            PlayerChrome.tintAction(action);
            action.setBackgroundTintList(ColorStateList.valueOf(JianV3.VIDEO_FILL));
            action.setCornerRadius(dp(JianUi.CONTROL_RADIUS));
        }
        global.setSingleLine(false);
        folder.setSingleLine(false);
        global.setMaxLines(2);
        folder.setMaxLines(2);
        JianUi.row(this,root,global,folder);
        search=JianUi.input(this,"搜索歌名或歌手");search.setSingleLine(true);
        search.setCompoundDrawables(AppIcons.drawable(this,"search",JianV3.ICON),null,null,null);
        search.setCompoundDrawablePadding(dp(10));
        JianUi.add(this,root,search,12);
        status=label("",13); status.setPadding(dp(4),dp(12),0,dp(12));
        root.addView(status);
        list = new ListView(this);
        list.setDivider(new ColorDrawable(JianV3.DIVIDER));
        list.setDividerHeight(dp(1));
        list.setBackgroundColor(Color.TRANSPARENT);
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int st,int count,int after) {}
            public void onTextChanged(CharSequence s,int st,int before,int count) { filter(s.toString()); }
            public void afterTextChanged(Editable e) {}
        });
        list.setOnItemClickListener((parent,view,position,id)->choose(matches.get(position)));
        setContentView(shell);
        tracks.addAll(MusicCatalog.load(this)); filter("");
        if(state!=null) {
            search.setText(state.getString("search",""));
            android.os.Parcelable position=state.getParcelable("listPosition");
            if(position!=null) list.post(()->list.onRestoreInstanceState(position));
        }
        String action=getIntent().getStringExtra("scanAction");
        if(state==null && "global".equals(action)) ensurePermission();
        else if(state==null && "folder".equals(action)) chooseFolder();
    }
    private String requiredPermission() {
        return Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_AUDIO:Manifest.permission.READ_EXTERNAL_STORAGE;
    }
    private void ensurePermission() {
        if(checkSelfPermission(requiredPermission())==PackageManager.PERMISSION_GRANTED) scan();
        else requestPermissions(new String[]{requiredPermission()},71);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if(request!=71) return;
        if(results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) scan();
        else {
            showStatus("未获音频读取权限。可重试“扫本机”，或在系统设置中允许读取。", JianUi.WARNING);
        }
    }
    private void scan() {
        showStatus("正在扫描本机音乐…", JianUi.WARNING);
        long current=++requestId;
        new Thread(() -> {
            try {
                List<MusicCatalog.Track> found=MusicCatalog.scanGlobal(this);
                List<MusicCatalog.Track> saved=MusicCatalog.replaceSource(this,MusicCatalog.GLOBAL,found);
                runOnUiThread(() -> {
                    if(isDestroyed()||current!=requestId) return;
                    tracks.clear(); tracks.addAll(saved); filter(search.getText().toString());
                });
            } catch(RuntimeException error) {
                runOnUiThread(() -> { if(!isDestroyed()&&current==requestId) showStatus("扫描失败。请检查音频权限后重试。", JianUi.ERROR); });
            }
        },"music-library-scan").start();
    }
    private void chooseFolder() {
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(picker,72); }
        catch(ActivityNotFoundException error) { showStatus("系统无文件夹选择器。可改用“扫本机”。", JianUi.ERROR); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=72 || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri folder=data.getData();
        try { getContentResolver().takePersistableUriPermission(folder,Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch(SecurityException error) { showStatus("无法保存访问权限，请重新选择文件夹。", JianUi.ERROR); return; }
        showStatus("正在扫描所选文件夹…", JianUi.WARNING);
        long current=++requestId;
        new Thread(() -> {
            try {
                List<MusicCatalog.Track> found=MusicCatalog.scanFolder(this,folder);
                List<MusicCatalog.Track> saved=MusicCatalog.replaceSource(this,"folder:"+folder,found);
                runOnUiThread(() -> {
                    if(isDestroyed()||current!=requestId) return;
                    tracks.clear(); tracks.addAll(saved); filter(search.getText().toString());
                });
            } catch(RuntimeException error) {
                runOnUiThread(() -> { if(!isDestroyed()&&current==requestId) showStatus("扫描失败，请重新选择可访问的文件夹。", JianUi.ERROR); });
            }
        },"music-folder-scan").start();
    }
    private void showStatus(String message, int color) {
        status.setTextColor(color);
        status.setText(message);
    }
    private void filter(String phrase) {
        String query=phrase.trim().toLowerCase(java.util.Locale.ROOT);
        matches.clear();
        for(int i=0;i<tracks.size();i++) {
            MusicCatalog.Track item=tracks.get(i);
            if(query.isEmpty() || item.title.toLowerCase(java.util.Locale.ROOT).contains(query)
                    || item.artist.toLowerCase(java.util.Locale.ROOT).contains(query)) matches.add(i);
        }
        showStatus(tracks.isEmpty()?"暂无音乐。扫描时过滤短于 30 秒的音频。":query.isEmpty()?
                "共 "+tracks.size()+" 首":matches.isEmpty()?"未找到匹配歌曲":"找到 "+matches.size()+" 首", JianV3.MUTED);
        ArrayAdapter<Integer> adapter=new ArrayAdapter<Integer>(this,android.R.layout.simple_list_item_1,matches) {
            @Override public View getView(int position,View reusable,android.view.ViewGroup parent) {
                MusicCatalog.Track track=tracks.get(getItem(position));
                LinearLayout row=new LinearLayout(MusicLibraryActivity.this); row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(12),dp(10),dp(10),dp(10));
                row.setMinimumHeight(dp(64));
                TextView title=label(track.title,15); title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END); row.addView(title);
                TextView subtitle=label((track.artist.isEmpty()?"未知歌手":track.artist)+"  ·  "+PlaybackRules.time(track.duration),12);
                subtitle.setTextColor(JianV3.MUTED); subtitle.setPadding(0,dp(4),0,0); row.addView(subtitle);
                return row;
            }
        };
        list.setAdapter(adapter);
    }
    private void choose(int selected) {
        long[] ids=new long[tracks.size()]; String[] uris=new String[tracks.size()];
        boolean mediaStoreOnly=true;
        for(int i=0;i<tracks.size();i++) {
            ids[i]=tracks.get(i).id; uris[i]=tracks.get(i).address;
            if(ids[i]<0) mediaStoreOnly=false;
        }
        Intent result=new Intent().setData(tracks.get(selected).uri());
        result.putExtra("playlistUris",uris);
        if(mediaStoreOnly) result.putExtra("playlistIds",ids);
        result.putExtra("playlistIndex",selected);
        result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(getIntent().getBooleanExtra("browseLibrary",false)) {
            result.setClass(this,PlayerActivity.class); startActivity(result);
        } else { setResult(RESULT_OK,result); finish(); }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("search",search.getText().toString());
        state.putParcelable("listPosition",list.onSaveInstanceState());
        super.onSaveInstanceState(state);
    }
}
