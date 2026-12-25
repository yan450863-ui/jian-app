package cn.jianapp;
import android.app.*;import android.content.*;import android.net.Uri;import android.os.*;import java.util.*;
final class ModuleRegistry {
 static final String HOST="cn.jianapp.offline";
 static final int API=1,HOST_VERSION=21;
 static final String[] IDS=ModuleCatalog.resourcePackIds().toArray(new String[0]);
 static final class Module {String id,title,pkg,entry,version;long bytes;Module(String i,String t,String p,String e,String v,long b){id=i;title=t;pkg=p;entry=e;version=v;bytes=b;}}
 static String title(String id){ModuleCatalog.Definition m=ModuleCatalog.find(id);return m==null?id:m.title;}
 static String details(String id){ModuleCatalog.Definition m=ModuleCatalog.find(id);return m==null?"":m.detail;}
 static List<Module> installed(Context c){
  List<Module> all=new ArrayList<>();
  for(String id:ModuleCatalog.resourcePackIds()){
   Module module=find(c,id);
   if(module!=null)all.add(module);
  }
  return all;
 }
 static Module find(Context c,String id){
  if(id==null||!ModuleDataStore.installed(c,id))return null;
  ModuleCatalog.Definition d=ModuleCatalog.find(id);
  org.json.JSONObject m=ModuleDataStore.metadata(c,id);
  return new Module(id,d.title,c.getPackageName(),d.entryActivity,m.optString("version",""),m.optLong("bytes",0));
 }
 static void launch(Activity a,Module m,Uri uri,String mime){if(ModuleRuntime.needsRestart(m.id)){ModuleRuntime.requestRestart(a);return;}Intent i=new Intent(uri==null?Intent.ACTION_MAIN:Intent.ACTION_VIEW).setClassName(a,m.entry);if(uri!=null){i.setDataAndType(uri,mime);i.setClipData(ClipData.newRawUri("文件",uri));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);if(m.id.equals("documents"))i.addFlags(a.getIntent().getFlags()&(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION));}try{a.startActivity(i);}catch(Exception e){ToolUi.error(a,"功能暂时无法打开，请检查数据包是否兼容。");}}
 static void open(Activity a,String id,Uri uri,String mime){Module m=find(a,id);if(m==null){ToolUi.error(a,"请先在模块管理器导入“"+title(id)+"”ZIP 数据包。");return;}launch(a,m,uri,mime);}
 static void files(Activity a){if(Build.VERSION.SDK_INT>=29)try{a.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_FILES));return;}catch(Exception ignored){}for(String p:new String[]{"com.google.android.documentsui","com.android.documentsui"})try{Intent i=a.getPackageManager().getLaunchIntentForPackage(p);if(i!=null){a.startActivity(i);return;}}catch(Exception ignored){}ToolUi.error(a,"系统未提供文件管理器入口，请从手机桌面打开“文件”。");}
}
