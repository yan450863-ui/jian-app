package cn.jianapp;
import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import cn.jianui.JianUi;

final class ToolUi {
 static final int BRAND=JianUi.BRAND,BRAND_STRONG=JianUi.BRAND_STRONG,ON_BRAND_STRONG=JianUi.ON_BRAND_STRONG,
 BRAND_CONTAINER=JianV3.SELECTION_FILL,ON_BRAND_CONTAINER=JianV3.ON_SELECTION_FILL,
 BACKGROUND=JianV3.BACKGROUND,SURFACE=JianV3.SURFACE,SURFACE_GROUP=JianV3.GROUP,
 TEXT_PRIMARY=JianV3.TEXT,TEXT_SECONDARY=JianV3.MUTED,ICON_DEFAULT=JianV3.ICON,
 OUTLINE_SUBTLE=JianV3.DIVIDER,OUTLINE_INTERACTIVE=JianV3.OUTLINE,
 PRESSED=JianUi.PRESSED,PRIMARY_PRESSED=JianUi.PRIMARY_PRESSED,DISABLED_TEXT=JianUi.DISABLED_TEXT,
 DISABLED_BG=JianUi.DISABLED_BG,SCRIM=JianUi.SCRIM,SUCCESS=JianUi.SUCCESS,SUCCESS_CONTAINER=JianUi.SUCCESS_CONTAINER,
 WARNING=JianUi.WARNING,WARNING_CONTAINER=JianUi.WARNING_CONTAINER,ERROR=JianUi.ERROR,ERROR_CONTAINER=JianUi.ERROR_CONTAINER,
 PROGRESS_TRACK=JianV3.PROGRESS_TRACK,BG=BACKGROUND,WHITE=TEXT_PRIMARY,TEXT=TEXT_PRIMARY,BLUE=BRAND_STRONG,ACCENT=BRAND_STRONG,
 SHELL=SURFACE_GROUP,MUTED=TEXT_SECONDARY,LINE=OUTLINE_SUBTLE,SOFT=BRAND_CONTAINER;
 static int dp(Activity a,int value){return Math.round(value*a.getResources().getDisplayMetrics().density);}
 static void window(Activity a){a.getWindow().setStatusBarColor(BG);a.getWindow().setNavigationBarColor(BG);a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);}
 static LinearLayout page(Activity a,String title){
  window(a);LinearLayout root=new LinearLayout(a);root.setOrientation(1);root.setBackgroundColor(BG);
  if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());int bottom=b.bottom;if(i.isVisible(WindowInsets.Type.ime()))bottom=Math.max(bottom,i.getInsets(WindowInsets.Type.ime()).bottom);v.setPadding(b.left,b.top,b.right,bottom);return i;});
  header(a,root,title);ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.setVerticalScrollBarEnabled(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
  LinearLayout content=new LinearLayout(a);content.setOrientation(1);content.setPadding(dp(a,JianUi.PAGE_HORIZONTAL),dp(a,12),dp(a,JianUi.PAGE_HORIZONTAL),dp(a,28));scroll.addView(content);a.setContentView(root);return content;
 }
 static void header(Activity a,LinearLayout parent,String title){
  LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(a,8),dp(a,4),dp(a,8),dp(a,4));row.setMinimumHeight(dp(a,JianUi.TOOLBAR_MIN_HEIGHT));row.setBackgroundColor(BG);row.setTag("jian-toolbar");
  boolean home=title.equals("简应用");
  if(home){ImageView mark=AppIcons.image(a,"modules",BLUE,28);row.addView(mark,new LinearLayout.LayoutParams(dp(a,48),dp(a,48)));}else row.addView(AppIcons.button(a,"back","返回",a::onBackPressed),new LinearLayout.LayoutParams(dp(a,48),dp(a,48)));
  TextView name=text(a,title,home?24:20);name.setTypeface(null,Typeface.BOLD);name.setMaxLines(1);name.setEllipsize(android.text.TextUtils.TruncateAt.END);LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(0,-2,1);titleParams.leftMargin=dp(a,4);row.addView(name,titleParams);
  if(home)row.addView(AppIcons.button(a,"modules","模块管理器",()->a.startActivity(new android.content.Intent().setClassName(a,"cn.jianapp.ModuleManagerActivity"))),new LinearLayout.LayoutParams(dp(a,48),dp(a,48)));
  if(!(a instanceof HelpActivity))row.addView(AppIcons.button(a,"help","使用帮助",()->HelpActivity.open(a)),new LinearLayout.LayoutParams(dp(a,48),dp(a,48)));
  parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
 }
 static GradientDrawable shape(Activity a,int color,int radius,int border){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(a,radius));if(border!=0)d.setStroke(dp(a,1),border);return d;}
 static TextView text(Activity a,String value,int size){TextView t=new TextView(a);t.setText(value);t.setTextSize(size);t.setTextColor(WHITE);t.setLineSpacing(dp(a,2),1);return t;}
 static TextView subtitle(Activity a,String s){TextView t=text(a,s,13);t.setTextColor(MUTED);return t;}
 static TextView status(Activity a,String s){TextView view=JianUi.status(a,s);statusTone(a,view,TEXT_SECONDARY,SURFACE_GROUP);return view;}
 static void statusTone(Activity a,TextView view,int ink,int fill){view.setTextColor(ink);view.setBackground(shape(a,fill,10,0));}
 static void section(Activity a,LinearLayout p,String title,String detail){TextView h=text(a,title,16);h.setTypeface(null,Typeface.BOLD);add(a,p,h,20);if(detail!=null&&!detail.isEmpty())add(a,p,subtitle(a,detail),5);}
 static EditText input(Activity a,String hint){return JianUi.input(a,hint);}
 static TextView button(Activity a,String s,Runnable action){TextView t=text(a,s,14);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(a,48));t.setPadding(dp(a,14),dp(a,12),dp(a,14),dp(a,12));t.setTypeface(null,Typeface.BOLD);t.setOnClickListener(v->action.run());t.setFocusable(true);t.setAccessibilityDelegate(new View.AccessibilityDelegate(){@Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info){super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName(Button.class.getName());}});styleButton(a,t,false);return t;}
 static void styleButton(Activity a,TextView t,boolean primary){
  JianUi.styleButton(a,t,primary);
 }
 static TextView primary(Activity a,String s,Runnable run){TextView t=button(a,s,run);styleButton(a,t,true);return t;}
 static TextView compact(Activity a,String s,Runnable run){return button(a,s,run);}
 static TextView headerAction(Activity a,String s,Runnable run){TextView t=button(a,s,run);JianUi.styleHeaderAction(a,t);return t;}
 static LinearLayout card(Activity a){LinearLayout view=JianUi.card(a);view.setBackground(shape(a,SURFACE,JianUi.CARD_RADIUS,LINE));return view;}
 static LinearLayout groupCard(Activity a){LinearLayout view=JianUi.groupCard(a);view.setBackground(shape(a,SURFACE_GROUP,JianUi.GROUP_RADIUS,0));return view;}
 static void styleInput(Activity a,EditText input){JianUi.styleInput(a,input);}
 static void styleInput(Activity a,EditText input,boolean error){JianUi.styleInput(a,input,error);}
 static void styleAddressInput(Activity a,EditText input){JianUi.styleAddressInput(a,input);}
 static void styleIconButton(Activity a,ImageButton button,int color){JianUi.styleIconButton(a,button,color);}
 static void styleHeaderAction(Activity a,TextView button){JianUi.styleHeaderAction(a,button);}
 static ColorStateList stateColors(int normal,int selected){return JianUi.stateColors(normal,selected);}
 static void leadingIcon(Activity a,LinearLayout p,String key){ImageView icon=AppIcons.image(a,key,BLUE,28);add(a,p,icon,0);icon.getLayoutParams().width=dp(a,32);icon.getLayoutParams().height=dp(a,32);}
 static String icon(String id){ModuleCatalog.Definition module=ModuleCatalog.find(id);return module==null?"folder":module.iconKey;}
 static void add(Activity a,LinearLayout p,View v,int gap){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(a,gap);p.addView(v,lp);}
 static void row(Activity a,LinearLayout p,View... views){LinearLayout r=new LinearLayout(a);boolean vertical=a.getResources().getDisplayMetrics().widthPixels/a.getResources().getDisplayMetrics().density<350&&a.getResources().getConfiguration().fontScale>1.15f;r.setOrientation(vertical?1:0);for(int i=0;i<views.length;i++){LinearLayout.LayoutParams lp=vertical?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1);if(vertical)lp.topMargin=i==0?0:dp(a,8);else if(i>0)lp.leftMargin=dp(a,8);r.addView(views[i],lp);}add(a,p,r,12);}
 static void error(Activity a,String s){if(!a.isDestroyed())new AlertDialog.Builder(a).setTitle("简应用").setMessage(s).setPositiveButton("知道了",null).show();}
}
