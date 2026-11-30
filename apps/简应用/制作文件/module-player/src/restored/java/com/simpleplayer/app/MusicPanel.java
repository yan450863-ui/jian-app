package com.simpleplayer.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import cn.jianapp.AppIcons;
import cn.jianapp.JianV3;
import cn.jianui.JianUi;
import java.util.ArrayList;

final class MusicPanel extends LinearLayout {
    private final ImageView cover, placeholder;
    private final TextView title, artist;
    private final ScrollView scroll;
    private final LinearLayout lyrics;
    private LyricsTimeline timeline = new LyricsTimeline();
    private final ArrayList<TextView> rows = new ArrayList<>();
    private int selected=-2;
    private long manualUntil;
    MusicPanel(Context context) {
        super(context); setOrientation(VERTICAL); setGravity(Gravity.CENTER_HORIZONTAL);
        setPadding(dp(24),dp(4),dp(24),0); setBackgroundColor(JianV3.BACKGROUND);
        cover=new ImageView(context); cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setContentDescription("音乐内嵌封面");
        android.graphics.drawable.GradientDrawable coverBack=new android.graphics.drawable.GradientDrawable();
        coverBack.setColor(JianV3.VIDEO_FILL); coverBack.setCornerRadius(dp(JianUi.CARD_RADIUS));
        cover.setBackground(coverBack); cover.setClipToOutline(true);
        int size=Math.min(dp(144),context.getResources().getDisplayMetrics().heightPixels/5);
        addView(cover,new LayoutParams(size,size)); cover.setVisibility(GONE);
        placeholder=AppIcons.image(context,"player",JianV3.VIDEO_INK,48);
        placeholder.setScaleType(ImageView.ScaleType.CENTER);
        placeholder.setContentDescription("无音乐封面");
        addView(placeholder,new LayoutParams(-1,dp(116)));
        title=text("",20); title.setTextColor(JianV3.TEXT); title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(0,dp(16),0,dp(4)); addView(title,new LayoutParams(-1,-2));
        artist=text("",13); artist.setPadding(0,0,0,dp(18)); addView(artist,new LayoutParams(-1,-2));
        scroll=new ScrollView(context); scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        lyrics=new LinearLayout(context); lyrics.setOrientation(VERTICAL); lyrics.setGravity(Gravity.CENTER);
        lyrics.setPadding(0,dp(12),0,dp(36)); scroll.addView(lyrics,new ScrollView.LayoutParams(-1,-2));
        addView(scroll,new LayoutParams(-1,0,1));
        scroll.setOnTouchListener((v,e)->{manualUntil=android.os.SystemClock.uptimeMillis()+5000;return false;});
        setLyrics("正在检测歌词…");
    }
    // Unused artwork/blank areas consume touches without invoking playback actions.
    @Override public boolean onTouchEvent(android.view.MotionEvent event) { return true; }
    private int dp(int v) { return Math.round(v*getResources().getDisplayMetrics().density); }
    private TextView text(String value,int size) {
        TextView v=new TextView(getContext()); v.setText(value); v.setTextSize(size);
        v.setTextColor(JianV3.MUTED); v.setGravity(Gravity.CENTER); return v;
    }
    void setInfo(Bitmap bitmap,String song,String performer) {
        cover.setImageBitmap(bitmap); cover.setVisibility(bitmap==null?GONE:VISIBLE);
        placeholder.setVisibility(bitmap==null?VISIBLE:GONE);
        title.setText(song);
        artist.setText(performer); artist.setVisibility(performer.isEmpty()?GONE:VISIBLE);
    }
    void setLyrics(String value) {
        timeline=LyricsTimeline.parse(value); selected=-2;
        lyrics.removeAllViews(); rows.clear();
        for(String line:timeline.lines) {
            TextView row=text(line,16); row.setPadding(dp(6),dp(10),dp(6),dp(10));
            rows.add(row); lyrics.addView(row,new LayoutParams(-1,-2));
        }
        scroll.scrollTo(0,0);
    }
    void update(long position) {
        if(timeline.times.isEmpty()) return;
        int current=timeline.current(position);
        if(current!=selected) {
            styleLyric(selected, false);
            styleLyric(current, true);
            selected=current;
        }
        if(current>=0 && android.os.SystemClock.uptimeMillis()>manualUntil) {
            TextView row=rows.get(current);
            int target=Math.max(0,row.getTop()-(scroll.getHeight()-row.getHeight())/2);
            if(Math.abs(scroll.getScrollY()-target)>dp(4)) scroll.smoothScrollTo(0,target);
        }
    }
    private void styleLyric(int index, boolean active) {
        if (index < 0 || index >= rows.size()) return;
        TextView line = rows.get(index);
        line.setTextColor(active ? JianV3.VIDEO_INK : JianV3.MUTED);
        line.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }
}
