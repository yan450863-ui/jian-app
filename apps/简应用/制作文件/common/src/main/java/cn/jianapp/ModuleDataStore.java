package cn.jianapp;

import android.content.*;import android.content.pm.*;import android.os.*;import android.util.AtomicFile;
import org.json.*;import java.io.*;import java.nio.charset.StandardCharsets;import java.security.CodeSigner;import java.security.MessageDigest;import java.security.cert.Certificate;import java.util.*;import java.util.jar.*;

/** Signed, resource-only ZIPs. No APK installation, dex loading or remote access. */
public final class ModuleDataStore {
 /** Compatibility snapshot; install authorization always consults the immutable catalog. */
 public static final String[] IDS=ModuleCatalog.resourcePackIds().toArray(new String[0]);
 static final long MAX_ARCHIVE=512L*1024*1024,MAX_EXPANDED=1024L*1024*1024;
 // The official module ZIP signer is independent of the host APK's distribution channel.
 private static final String OFFICIAL_PACK_SIGNER = "4e60eaf9eb73a1aed7ad56e9cc407de7916c2dc527722c39b66c1314f24adeaa";
 public static final class Pack {public final File archive;public final JSONObject meta;public final String id,title,version;public final long bytes;Pack(File f,JSONObject m)throws Exception{archive=f;meta=m;id=m.getString("id");title=m.getString("title");version=m.getString("version");bytes=m.getLong("bytes");}}
 public static boolean known(String id){return ModuleCatalog.isResourcePack(id);}
 static File base(Context c){return new File(c.getFilesDir(),"data-modules");}
 public static synchronized void pruneInterruptedImports(Context c){erase(new File(c.getCacheDir(),"module-preview"));for(String id:IDS){File home=new File(base(c),id);String current=null;File pointer=new File(home,"current");if(pointer.isFile())try{current=new String(new AtomicFile(pointer).readFully(),StandardCharsets.UTF_8);if(!current.matches("[a-f0-9-]{36}"))continue;}catch(Exception e){continue;}File[] candidates=home.listFiles();if(candidates!=null)for(File f:candidates)if(f.isDirectory()&&f.getName().matches("[a-f0-9-]{36}")&&!f.getName().equals(current))erase(f);}}
 public static File root(Context c,String id)throws IOException{if(!known(id))throw new IOException("未知功能，请更新主程序。");if(!ModuleRuntime.canReadModule(id))throw new IOException("功能正在更新或删除，请稍后打开。");try{File home=new File(base(c),id);String current=new String(new AtomicFile(new File(home,"current")).readFully(),StandardCharsets.UTF_8);if(!current.matches("[a-f0-9-]{36}"))throw new IOException();File f=new File(home,current);if(!new File(f,"module.json").isFile())throw new IOException();return f;}catch(Exception e){throw new IOException("请先在模块管理器导入“"+ModuleRegistry.title(id)+"”数据包。");}}
 public static boolean installed(Context c,String id){try{root(c,id);return true;}catch(Exception e){return false;}}
 public static JSONObject metadata(Context c,String id){try{return new JSONObject(new String(read(new FileInputStream(new File(root(c,id),"module.json")),32768),StandardCharsets.UTF_8));}catch(Exception e){return new JSONObject();}}
 public static InputStream asset(Context c,String id,String path)throws IOException{ModuleLifecycleGate.Lease lease=ModuleRuntime.tryUseModule(id);if(lease==null)throw new IOException("功能正在变更，请稍后重试。");try{safe(path);File dir=new File(root(c,id),"assets").getCanonicalFile(),f=new File(dir,path).getCanonicalFile();if(!f.getPath().startsWith(dir.getPath()+File.separator))throw new IOException("无效资源路径");return new FilterInputStream(new FileInputStream(f)){public void close()throws IOException{try{super.close();}finally{lease.close();}}};}catch(IOException|RuntimeException failure){lease.close();throw failure;}}
 static void safe(String path)throws IOException{if(path==null||path.isEmpty()||path.startsWith("/")||path.contains("\\")||path.contains(":"))throw new IOException("无效数据包路径");for(String p:path.split("/"))if(p.equals("..")||p.equals("."))throw new IOException("无效数据包路径");}
 static byte[] read(InputStream input,long max)throws IOException{try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("数据超过限制");out.write(b,0,n);}return out.toByteArray();}}
 static void copy(InputStream in,File target,long max)throws IOException{try(InputStream input=in;OutputStream out=new FileOutputStream(target)){byte[] b=new byte[65536];long size=0;int n;while((n=input.read(b))!=-1){size+=n;if(size>max)throw new IOException("数据包超过大小限制");out.write(b,0,n);}}}
 static Set<String> certificates(Context c) throws Exception {
  Set<String> allowed = new HashSet<>();
  allowed.add(OFFICIAL_PACK_SIGNER);
  if ((c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
   PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(),
           Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
   android.content.pm.Signature[] signers = Build.VERSION.SDK_INT >= 28 ? p.signingInfo.getApkContentsSigners() : p.signatures;
   if (signers != null) for (android.content.pm.Signature signer : signers) allowed.add(fingerprint(signer.toByteArray()));
  }
  return allowed;
 }
 private static String fingerprint(byte[] certificate) throws java.security.NoSuchAlgorithmException {
  byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate);
  StringBuilder hex = new StringBuilder(64);
  for (byte value : digest) hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
  return hex.toString();
 }
 static void trusted(JarEntry entry, Set<String> allowed) throws IOException {
  CodeSigner[] signers = entry.getCodeSigners();
  if (signers != null) for (CodeSigner signer : signers) {
   List<? extends Certificate> chain = signer.getSignerCertPath().getCertificates();
   try {
    if (!chain.isEmpty() && allowed.contains(fingerprint(chain.get(0).getEncoded()))) return;
   } catch (java.security.GeneralSecurityException failure) {
    throw new IOException("无法验证数据包签名。", failure);
   }
  }
  throw new IOException("数据包签名不匹配，已停止导入。");
 }
 static Pack header(Context c,File archive)throws Exception{Set<String> allowed=certificates(c);try(JarFile zip=new JarFile(archive,true)){JarEntry h=zip.getJarEntry("module.json");if(h==null)throw new IOException("请选择简应用 ZIP 数据模块，不支持 APK 安装。");JSONObject m=new JSONObject(new String(read(zip.getInputStream(h),32768),StandardCharsets.UTF_8));trusted(h,allowed);String id=m.getString("id");if(m.getInt("format")!=1||!known(id))throw new IOException("不支持此数据模块；条码扫描和文字识别已移除。");if(m.getInt("minHost")>ModuleRegistry.HOST_VERSION)throw new IOException("此功能需要更新主程序。");String abi=m.optString("abi","");if(!abi.isEmpty()&&!Arrays.asList(Build.SUPPORTED_ABIS).contains(abi))throw new IOException("数据包不适合本机处理器："+abi);if(!m.getString("version").matches("[0-9]+\\.[0-9]+\\.[0-9]+")||m.getString("title").length()>40)throw new IOException("模块信息无效");Set<String> names=new HashSet<>();long size=0;int count=0;Enumeration<JarEntry> entries=zip.entries();while(entries.hasMoreElements()){JarEntry e=entries.nextElement();safe(e.getName());if(!names.add(e.getName())||++count>8192)throw new IOException("模块目录重复或过多");if(e.isDirectory()||e.getName().startsWith("META-INF/"))continue;if(!e.getName().equals("module.json")&&!e.getName().startsWith("assets/")&&!e.getName().startsWith("lib/"))throw new IOException("数据包包含不支持的文件");String lower=e.getName().toLowerCase(Locale.ROOT);if(lower.endsWith(".apk")||lower.endsWith(".dex")||lower.endsWith(".class")||lower.endsWith(".jar"))throw new IOException("不支持程序插件，请更新主程序后使用对应数据包。");if(e.getSize()<0||(size+=e.getSize())>MAX_EXPANDED)throw new IOException("模块展开后超过大小限制");}if(size!=m.getLong("bytes"))throw new IOException("模块大小信息不一致");return new Pack(archive,m);}}
 public static List<Pack> preview(Context c,InputStream source,File temp)throws Exception{if(!temp.mkdirs()&&!temp.isDirectory())throw new IOException("无法准备导入目录");File file=new File(temp,"source.zip");try{copy(source,file,MAX_ARCHIVE);try(JarFile zip=new JarFile(file)){if(zip.getEntry("module.json")!=null)return Collections.singletonList(header(c,file));List<Pack> packs=new ArrayList<>();Set<String> ids=new HashSet<>(),paths=new HashSet<>();long total=0;int count=0;Enumeration<JarEntry> entries=zip.entries();while(entries.hasMoreElements()){JarEntry e=entries.nextElement();safe(e.getName());if(!paths.add(e.getName())||++count>64)throw new IOException("合集目录无效");if(e.isDirectory())continue;if(e.getName().endsWith(".zip")){if(packs.size()>=16||e.getSize()<0||(total+=e.getSize())>MAX_ARCHIVE)throw new IOException("功能合集过大");File nested=new File(temp,UUID.randomUUID()+".zip");copy(zip.getInputStream(e),nested,MAX_ARCHIVE);Pack p=header(c,nested);if(!ids.add(p.id))throw new IOException("合集中有重复功能");packs.add(p);}else{read(zip.getInputStream(e),65536);}}if(packs.isEmpty())throw new IOException("ZIP 内没有简应用数据模块。");return packs;}}catch(Exception e){erase(temp);throw e;}}
 public static void install(Context c,Pack pack)throws Exception{requireNoOuterMonitor();Pack checked=header(c,pack.archive);try(ModuleLifecycleGate.Lease change=ModuleRuntime.beginChange(checked.id);ModuleRuntime.PdfLease pdf=ModuleRuntime.lockPdfChange(c,checked.id)){synchronized(ModuleDataStore.class){installLocked(c,checked);}}}
 /** Compare the user-approved installed version inside the mutation, never under a caller-owned monitor.
  * expectedVersion="" means no installed pack; null is invalid, not an unconditional install.
  * The gate is acquired BEFORE the class monitor; version comparison and pointer commit share both.
  */
 public static void installIfCurrent(Context c,Pack pack,String expectedVersion)throws Exception{
  requireNoOuterMonitor();
  if(expectedVersion==null||(!expectedVersion.isEmpty()&&!expectedVersion.matches("[0-9]+\\.[0-9]+\\.[0-9]+")))throw new IllegalArgumentException("Approved version required");
  Pack checked=header(c,pack.archive);
  if(!checked.id.equals(pack.id)||!checked.version.equals(pack.version))throw new IOException("缓存数据包发生变化，请重新扫描。");
  try(ModuleLifecycleGate.Lease change=ModuleRuntime.beginChange(checked.id);ModuleRuntime.PdfLease pdf=ModuleRuntime.lockPdfChange(c,checked.id)){
   synchronized(ModuleDataStore.class){
    String current=installedVersionForChange(c,checked.id);
    if(!expectedVersion.equals(current))throw new IOException("已装版本发生变化，请重新确认后重试。");
    installLocked(c,checked);
   }
  }
 }
 /** Strict read: an unreadable current pointer/metadata must not be mistaken for an uninstalled pack. */
 private static String installedVersionForChange(Context c,String id)throws IOException{
  File pointer=new File(new File(base(c),id),"current");
  if(!pointer.exists()&&!new File(pointer.getPath()+".bak").exists())return "";
  try{JSONObject meta=new JSONObject(new String(read(new FileInputStream(new File(root(c,id),"module.json")),32768),StandardCharsets.UTF_8));String version=meta.getString("version");if(!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+"))throw new IOException();return version;}catch(Exception failure){throw new IOException("无法核对已装版本，请重新扫描或修复数据包。");}
 }
 private static void requireNoOuterMonitor(){if(Thread.holdsLock(ModuleDataStore.class))throw new IllegalStateException("Do not hold ModuleDataStore.class while requesting a lifecycle change; use installIfCurrent");}
 private static void installLocked(Context c,Pack checked)throws Exception{if(checked.id.equals("pdf"))ModuleRuntime.preparePdfChangeLocked(c);if(checked.id.equals("player"))c.stopService(new Intent().setClassName(c,"com.simpleplayer.app.PlaybackService"));File home=new File(base(c),checked.id);if(!home.mkdirs()&&!home.isDirectory())throw new IOException("无法创建模块目录");File stage=new File(home,UUID.randomUUID().toString());if(!stage.mkdir())throw new IOException("无法准备资源目录");Set<String> allowed=certificates(c);long total=0;try(JarFile zip=new JarFile(checked.archive,true)){Enumeration<JarEntry> items=zip.entries();while(items.hasMoreElements()){JarEntry e=items.nextElement();if(e.isDirectory()||e.getName().startsWith("META-INF/"))continue;safe(e.getName());File out=new File(stage,e.getName());if(!out.getCanonicalPath().startsWith(stage.getCanonicalPath()+File.separator))throw new IOException("非法资源路径");File parent=out.getParentFile();if(!parent.mkdirs()&&!parent.isDirectory())throw new IOException("无法创建资源目录");if((total+=e.getSize())>MAX_EXPANDED)throw new IOException("模块展开过大");copy(zip.getInputStream(e),out,Math.min(MAX_EXPANDED,e.getSize()));trusted(e,allowed);if(out.length()!=e.getSize())throw new IOException("资源长度不一致");if(e.getName().startsWith("lib/"))out.setReadOnly();}AtomicFile pointer=new AtomicFile(new File(home,"current"));FileOutputStream stream=pointer.startWrite();try{stream.write(stage.getName().getBytes(StandardCharsets.UTF_8));pointer.finishWrite(stream);}catch(Exception e){pointer.failWrite(stream);throw e;}ModuleRuntime.changed(checked.id);for(File old:Optional.ofNullable(home.listFiles()).orElse(new File[0]))if(old.isDirectory()&&!old.equals(stage))erase(old);}catch(Exception e){erase(stage);throw e;}}
 public static void remove(Context c,String id)throws Exception{requireNoOuterMonitor();if(!known(id))throw new IOException("未知功能");try(ModuleLifecycleGate.Lease change=ModuleRuntime.beginChange(id);ModuleRuntime.PdfLease pdf=ModuleRuntime.lockPdfChange(c,id)){synchronized(ModuleDataStore.class){removeLocked(c,id);}}}
 private static void removeLocked(Context c,String id)throws Exception{if(id.equals("pdf"))ModuleRuntime.preparePdfChangeLocked(c);if(id.equals("player"))c.stopService(new Intent().setClassName(c,"com.simpleplayer.app.PlaybackService"));erase(new File(base(c),id));ModuleRuntime.changed(id);if(installed(c,id))throw new IOException("删除未完成，请重新打开后重试。");}
 static void erase(File f){if(f==null)return;if(f.isDirectory()&&!java.nio.file.Files.isSymbolicLink(f.toPath())){File[] children=f.listFiles();if(children!=null)for(File child:children)erase(child);}f.delete();}
}

