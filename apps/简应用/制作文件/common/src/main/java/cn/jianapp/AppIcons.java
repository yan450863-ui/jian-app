package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import cn.jianapp.common.R;
import cn.jianui.JianUi;

/** Lucide 0.468.0 geometry, bundled locally. See assets/licenses/lucide. */
public final class AppIcons {
 private AppIcons(){}
 public static int resource(String key){switch(key){case "home":return R.drawable.ic_ui_home;
case "bookmark":return R.drawable.ic_ui_bookmark;
case "tabs":return R.drawable.ic_ui_tabs;
case "globe":return R.drawable.ic_ui_globe;
case "back":return R.drawable.ic_ui_back;
case "more":return R.drawable.ic_ui_more;
case "help":return R.drawable.ic_ui_help;
case "add":return R.drawable.ic_ui_add;
case "close":return R.drawable.ic_ui_close;
case "undo":return R.drawable.ic_ui_undo;
case "redo":return R.drawable.ic_ui_redo;
case "bold":return R.drawable.ic_ui_bold;
case "italic":return R.drawable.ic_ui_italic;
case "heading":return R.drawable.ic_ui_heading;
case "list":return R.drawable.ic_ui_list;
case "ordered_list":return R.drawable.ic_ui_ordered_list;
case "task":return R.drawable.ic_ui_task;
case "quote":return R.drawable.ic_ui_quote;
case "code":return R.drawable.ic_ui_code;
case "table":return R.drawable.ic_ui_table;
case "link":return R.drawable.ic_ui_link;
case "search":return R.drawable.ic_ui_search;
case "outline":return R.drawable.ic_ui_outline;
case "chevron_down":return R.drawable.ic_ui_chevron_down;
case "chevron_right":return R.drawable.ic_ui_chevron_right;
case "check":return R.drawable.ic_ui_check;
case "save":return R.drawable.ic_ui_save;
case "folder":return R.drawable.ic_ui_folder;
case "file":return R.drawable.ic_ui_file;
case "copy":return R.drawable.ic_ui_copy;
case "print":return R.drawable.ic_ui_print;
case "source":return R.drawable.ic_ui_source;
case "preview":return R.drawable.ic_ui_preview;
case "previous":return R.drawable.ic_ui_previous;
case "next":return R.drawable.ic_ui_next;
case "pdf":return R.drawable.ic_ui_pdf;
case "video":return R.drawable.ic_ui_video;
case "download":return R.drawable.ic_ui_download;
case "package":return R.drawable.ic_ui_package;
case "player":return R.drawable.ic_ui_player;
case "refresh":return R.drawable.ic_ui_refresh;
case "share":return R.drawable.ic_ui_share;
case "info":return R.drawable.ic_ui_info;
case "settings":return R.drawable.ic_ui_settings;
case "play":return R.drawable.ic_ui_play;
case "pause":return R.drawable.ic_ui_pause;
case "rewind":return R.drawable.ic_ui_rewind;
case "forward":return R.drawable.ic_ui_forward;
case "rotate":return R.drawable.ic_ui_rotate;
case "expand":return R.drawable.ic_ui_expand;
case "ratio":return R.drawable.ic_ui_ratio;
case "volume":return R.drawable.ic_ui_volume;
case "modules":return R.drawable.ic_ui_modules;
case "trash":return R.drawable.ic_ui_trash;
case "clock":return R.drawable.ic_ui_clock;
case "keyboard":return R.drawable.ic_ui_keyboard;
case "edit":return R.drawable.ic_ui_edit;
case "image":return R.drawable.ic_ui_image;
case "check_circle":return R.drawable.ic_ui_check_circle;
case "lock":return R.drawable.ic_ui_lock;
 default:return R.drawable.ic_ui_file;
 }}
 public static Drawable drawable(Context c,String key,int color){Drawable d=c.getDrawable(resource(key)).mutate();d.setTint(color);int n=Math.round(24*c.getResources().getDisplayMetrics().density);d.setBounds(0,0,n,n);return d;}
 public static ImageView image(Context c,String key,int color,int sizeDp){ImageView v=new ImageView(c);v.setImageDrawable(drawable(c,key,color));v.setScaleType(ImageView.ScaleType.FIT_CENTER);v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);int n=Math.round(sizeDp*c.getResources().getDisplayMetrics().density);v.setMinimumWidth(n);v.setMinimumHeight(n);return v;}
 public static ImageButton button(Activity a,String key,String description,Runnable action){ImageButton v=new ImageButton(a);v.setImageDrawable(drawable(a,key,JianUi.ICON_DEFAULT));v.setContentDescription(description);v.setTooltipText(description);v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);int size=Math.round(48*a.getResources().getDisplayMetrics().density),pad=Math.round(12*a.getResources().getDisplayMetrics().density);v.setMinimumWidth(size);v.setMinimumHeight(size);v.setPadding(pad,pad,pad,pad);JianUi.styleIconButton(a,v,JianUi.ICON_DEFAULT);v.setOnClickListener(x->action.run());return v;}
}
