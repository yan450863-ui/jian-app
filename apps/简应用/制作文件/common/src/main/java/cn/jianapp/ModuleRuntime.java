package cn.jianapp;
import android.app.*;import android.content.*;import android.os.*;import java.io.*;import java.util.*;

/** All feature Java is in the host. Only authenticated engine resources are external. */
public final class ModuleRuntime {
 private static final ModuleLifecycleGate lifecycle=new ModuleLifecycleGate();
 private static volatile java.util.function.BooleanSupplier taskStateReady=()->true;
 public static void setTaskStateReady(java.util.function.BooleanSupplier ready){taskStateReady=Objects.requireNonNull(ready);}
 public static ModuleLifecycleGate.Lease tryUseModule(String id){return lifecycle.tryAcquire(id);}
 public static boolean canReadModule(String id){return lifecycle.canRead(id);}
 public static String moduleForCapability(String id){return ModuleCatalog.leaseForCapability(id);}
 /** Change admission runs between Activity lifecycle messages, never waits for task workers. */
 static ModuleLifecycleGate.Lease beginChange(String id)throws IOException{
  if(!taskStateReady.getAsBoolean())throw new IOException("任务状态正在恢复，请稍后重试。");
  Thread owner=Thread.currentThread();
  java.util.concurrent.Callable<ModuleLifecycleGate.Lease> admit=()->{synchronized(ModuleRuntime.class){if(active(id))return null;return lifecycle.tryChange(id,owner);}};
  try{ModuleLifecycleGate.Lease lease;if(Looper.myLooper()==Looper.getMainLooper())lease=admit.call();else{java.util.concurrent.FutureTask<ModuleLifecycleGate.Lease> task=new java.util.concurrent.FutureTask<>(admit);new Handler(Looper.getMainLooper()).post(task);lease=task.get();}if(lease==null)throw new IOException("该功能仍有页面或后台任务，请完成后再更新或删除。");return lease;}catch(IOException e){throw e;}catch(Exception e){throw new IOException("无法取得模块变更保护。",e);}
 }
 private static final Map<String,java.util.ArrayDeque<ModuleLifecycleGate.Lease>> uiLeases=new HashMap<>();
 private static volatile java.util.function.Consumer<String> taskInputReleaser=id->{};
 /** Host installs this callback; libraries never depend on the app module. */
 public static void setTaskInputReleaser(java.util.function.Consumer<String> callback){taskInputReleaser=java.util.Objects.requireNonNull(callback);}
 public static void releaseTaskInput(String taskId){if(taskId!=null&&taskId.matches("[0-9a-fA-F-]{36}"))taskInputReleaser.accept(taskId);}
 private static Context context;private static final Map<String,Integer> users=new HashMap<>();private static final Set<String> nativeUsed=new HashSet<>(),restart=new HashSet<>(),loadedLibraries=new HashSet<>();private static String videoId;
 public static synchronized void init(Context c){context=c.getApplicationContext();}
 static synchronized void enter(String id){users.put(id,users.getOrDefault(id,0)+1);ModuleLifecycleGate.Lease lease=lifecycle.tryAcquire(id);if(lease!=null)uiLeases.computeIfAbsent(id,key->new java.util.ArrayDeque<>()).add(lease);}
 static synchronized void leave(String id){int count=Math.max(0,users.getOrDefault(id,0)-1);users.put(id,count);if(count==0){java.util.ArrayDeque<ModuleLifecycleGate.Lease> leases=uiLeases.remove(id);if(leases!=null)for(ModuleLifecycleGate.Lease lease:leases)lease.close();}}
 static synchronized boolean active(String id){return users.getOrDefault(id,0)>0||lifecycle.isInUse(id);}
 static synchronized void changed(String id){if(nativeUsed.contains(id)){restart.add(id);if(id.equals("video")||id.equals("bili")){restart.add("video");restart.add("bili");}}}
 static synchronized boolean needsRestart(String id){return restart.contains(id);}
 static final class PdfLease implements AutoCloseable {
  private final RandomAccessFile file;private final java.nio.channels.FileLock lock;
  private PdfLease(RandomAccessFile file,java.nio.channels.FileLock lock){this.file=file;this.lock=lock;}
  public void close(){try{lock.release();}catch(IOException ignored){}try{file.close();}catch(IOException ignored){}}
 }
 private static final ThreadLocal<PdfLease> conversionLease=new ThreadLocal<>();
 static PdfLease lockPdfChange(Context c,String id)throws IOException{return "pdf".equals(id)?tryPdfLock(c):null;}
 private static PdfLease tryPdfLock(Context c)throws IOException{
  RandomAccessFile file=new RandomAccessFile(new File(c.getFilesDir(),"module-pdf.lifecycle.lock"),"rw");
  try{java.nio.channels.FileLock lock=file.getChannel().tryLock();if(lock==null)throw new IOException("Word 模块正在转换或更新，请稍后重试。");return new PdfLease(file,lock);}catch(IOException|java.nio.channels.OverlappingFileLockException failure){try{file.close();}catch(IOException ignored){}throw new IOException("Word 模块正在转换或更新，请稍后重试。",failure);}
 }
 public static void pdfBusy(Context c,boolean busy)throws IOException{File marker=new File(c.getFilesDir(),"converter-busy");if(busy){PdfLease lease=tryPdfLock(c);conversionLease.set(lease);try(FileWriter w=new FileWriter(marker)){w.write(Integer.toString(android.os.Process.myPid()));}catch(IOException failure){conversionLease.remove();lease.close();throw failure;}}else{PdfLease lease=conversionLease.get();if(lease!=null){marker.delete();conversionLease.remove();lease.close();}}}
 static void preparePdfChange(Context c)throws IOException{try(PdfLease lease=tryPdfLock(c)){preparePdfChangeLocked(c);}}
 /** Caller already owns the cross-process PDF file lock. */
 static void preparePdfChangeLocked(Context c){File marker=new File(c.getFilesDir(),"converter-busy");ActivityManager am=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);List<ActivityManager.RunningAppProcessInfo> processes=am.getRunningAppProcesses();if(processes!=null)for(ActivityManager.RunningAppProcessInfo p:processes)if(p.uid==android.os.Process.myUid()&&p.processName.equals(c.getPackageName()+":converter"))android.os.Process.killProcess(p.pid);marker.delete();}
 public static synchronized void loadPdfLibrary(String name){load("pdf",name);}
 public static synchronized void loadPlayerLibrary(String name){load("player",name);}
 public static synchronized void loadVideoLibrary(String name){try(ModuleLifecycleGate.Lease lease=requireUse("video")){if(videoId==null){boolean v=ModuleDataStore.installed(context,"video"),b=ModuleDataStore.installed(context,"bili");long vr=ModuleDataStore.metadata(context,"video").optLong("engineRevision",0),br=ModuleDataStore.metadata(context,"bili").optLong("engineRevision",0);videoId=b&&(!v||br>vr)?"bili":"video";}load(videoId,name);nativeUsed.add("video");nativeUsed.add("bili");}}
 private static ModuleLifecycleGate.Lease requireUse(String id){ModuleLifecycleGate.Lease lease=tryUseModule(id);if(lease==null)throw new UnsatisfiedLinkError("功能正在变更，请稍后重试。");return lease;}
 private static void load(String id,String name){try(ModuleLifecycleGate.Lease lease=requireUse(id)){loadLeased(id,name);}}
 private static void loadLeased(String id,String name){if(context==null)throw new UnsatisfiedLinkError("简应用尚未初始化");if(!name.matches("[a-zA-Z0-9_+-]+"))throw new UnsatisfiedLinkError("无效引擎名称");try{File root=ModuleDataStore.root(context,id);org.json.JSONObject meta=ModuleDataStore.metadata(context,id);String abi=meta.optString("abi",Build.SUPPORTED_ABIS[0]);File folder=new File(root,"lib/"+abi);loadFile(folder,"lib"+name+".so",meta.optJSONObject("dependencies"),new HashSet<>());nativeUsed.add(id);}catch(IOException e){UnsatisfiedLinkError error=new UnsatisfiedLinkError(e.getMessage());error.initCause(e);throw error;}}
 private static void loadFile(File folder,String filename,org.json.JSONObject deps,Set<String> pending)throws IOException{if(!filename.matches("lib[a-zA-Z0-9_+.-]+\\.so"))throw new IOException("引擎依赖名称无效");File lib=new File(folder,filename);String path=lib.getAbsolutePath();if(loadedLibraries.contains(path))return;if(!lib.isFile())throw new IOException("缺少引擎 "+filename);if(!pending.add(path))throw new IOException("引擎存在循环依赖");org.json.JSONArray required=deps==null?null:deps.optJSONArray(filename);if(required!=null)for(int i=0;i<required.length();i++){String dep=required.optString(i);if(dep.matches("lib[a-zA-Z0-9_+.-]+\\.so")&&new File(folder,dep).isFile())loadFile(folder,dep,deps,pending);}System.load(path);loadedLibraries.add(path);pending.remove(path);}
 static String feature(Activity a){return ModuleCatalog.resourceModuleForActivity(a.getClass().getName());}
 static void requestRestart(Activity a){try{preparePdfChange(a);}catch(IOException e){ToolUi.error(a,"Word 正在转换，请完成后再关闭简应用。");return;}new AlertDialog.Builder(a).setTitle("重新打开后生效").setMessage("该功能的引擎已载入内存。请关闭简应用后重新打开，让此次更新或删除完全生效。").setNegativeButton("稍后",null).setPositiveButton("关闭简应用",(d,w)->{a.finishAffinity();android.os.Process.killProcess(android.os.Process.myPid());}).show();}
}
