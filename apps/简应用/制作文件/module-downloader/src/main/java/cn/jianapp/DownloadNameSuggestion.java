package cn.jianapp;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.URI;
import java.util.Collections;
import java.util.concurrent.*;
import cn.jianapp.downloader.core.DownloadEngine;
import cn.jianapp.downloader.core.DownloadFileNames;
import cn.jianapp.downloader.core.HttpTransport;

/** One optional, bounded metadata probe. Does not enqueue, download a body, or overwrite user input. */
final class DownloadNameSuggestion implements AutoCloseable {
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(0, 2, 15, TimeUnit.SECONDS,
            new SynchronousQueue<>(), r -> new Thread(r, "download-name"), new ThreadPoolExecutor.AbortPolicy());
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView label, fill;
    private final EditText input;
    private DownloadEngine.Control control;
    private int generation;
    private boolean closed;
    private String found;

    DownloadNameSuggestion(Activity activity, LinearLayout parent, EditText input) {
        this.activity=activity;this.input=input;
        LinearLayout row=new LinearLayout(activity);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        label=ToolUi.subtitle(activity, "");label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        fill=DownloadUi.action(DownloadUi.theme(activity),"填入",null,false,()->{
            if(found!=null){input.setText(found);input.setSelection(input.length());}
        });fill.setVisibility(View.GONE);row.addView(fill,new LinearLayout.LayoutParams(-2,-2));
        ToolUi.add(activity,parent,row,4);
    }
    void watch(EditText url) {
        url.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){lookup(s.toString().trim(),600);}
            public void afterTextChanged(Editable value){}
        });
    }
    void lookup(String url,int delay) {
        if(closed)return;int token=++generation;
        main.removeCallbacksAndMessages(null);if(control!=null)control.stop();found=null;fill.setVisibility(View.GONE);
        if(url.isEmpty()){label.setText("");return;}
        label.setText("正在识别文件名…");
        main.postDelayed(()->{
            if(closed||token!=generation)return;
            DownloadEngine.Control probe=new DownloadEngine.Control();control=probe;
            main.postDelayed(()->{probe.stop();publish(token,urlName(url));},8000);
            try{WORK.execute(()->{
                String name=null;
                try{
                    URI uri=URI.create(url);HttpTransport.validateHttpUri(uri);
                    try(HttpTransport.Response response=HttpTransport.open(uri,uri,Collections.emptyMap(),"bytes=0-0",null,probe)){
                        if(response.status()==200||response.status()==206)name=DownloadFileNames.suggestion(response.header("Content-Disposition"),response.uri());
                    }
                    if(name==null)name=DownloadFileNames.suggestion(null,uri);
                }catch(Exception unavailable){name=urlName(url);}
                String result=name;main.post(()->publish(token,result));
            });}catch(RejectedExecutionException busy){publish(token,null);}
        },delay);
    }
    private static String urlName(String raw){try{URI uri=URI.create(raw);HttpTransport.validateHttpUri(uri);return DownloadFileNames.suggestion(null,uri);}catch(Exception invalid){return null;}}
    private void publish(int token,String name){
        if(closed||activity.isDestroyed()||token!=generation)return;
        generation++;main.removeCallbacksAndMessages(null);found=name;
        label.setText(name==null?"未找到文件名，可手动填写":name);
        fill.setVisibility(name==null?View.GONE:View.VISIBLE);fill.setContentDescription(name==null?"填入文件名":"填入文件名："+name);
    }
    public void close(){closed=true;generation++;main.removeCallbacksAndMessages(null);if(control!=null)control.stop();}
}
