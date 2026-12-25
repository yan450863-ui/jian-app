package cn.jianapp.downloader;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import cn.jianapp.downloader.core.*;
import cn.jianapp.contract.TaskUpdate;
import cn.jianapp.contract.TaskState;
import cn.jianapp.contract.ErrorCode;
import java.io.*;
import java.net.URI;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Same-process facade. Only the host's authenticated gateway may call enqueueAuthorized. */
public final class Downloads {
    private static volatile Downloads instance;
    private final Context context;
    private final EncryptedTaskStore store;
    private final File root;
    private final LinkedHashMap<String,DownloadTask> tasks=new LinkedHashMap<>();
    private final Map<String,DownloadEngine.Control> running=new HashMap<>();
    private final ExecutorService workers=pool(2);
    private final ExecutorService cleanup=pool(1);
    private final TaskUpdateRelay taskUpdates=new TaskUpdateRelay(this,pool(1));
    private final Set<String> cleaning=new HashSet<>();
    private final Map<String,AtomicBoolean> conversions=new HashMap<>();
    private final Set<String> removing=new HashSet<>();
    private final Set<String> terminalPending=new HashSet<>(), terminalWriting=new HashSet<>(), terminalAcknowledged=new HashSet<>();
    private TerminalUpdateListener terminalListener;
    private boolean backgroundJobActive, backgroundJobScheduled;
    private String persistenceError="";
    private static ExecutorService pool(int count){
        ThreadPoolExecutor executor=new ThreadPoolExecutor(count,count,30,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
        executor.allowCoreThreadTimeOut(true);return executor;
    }

    public static Downloads get(Context context) {
        if(instance==null) synchronized(Downloads.class) {
            if(instance==null) instance=new Downloads(context.getApplicationContext());
        }
        return instance;
    }
    private Downloads(Context c) {
        context=c;root=new File(c.getNoBackupFilesDir(),"downloads");store=new EncryptedTaskStore(c);
        if(!root.mkdirs()&&!root.isDirectory()) persistenceError="无法建立下载目录。";
        try {
            for(DownloadTask t:store.read()) {
                if(t.active()){
                    t.state=t.background?DownloadTask.State.QUEUED:DownloadTask.State.PAUSED;
                    t.error=t.background?"等待系统继续下载。":"上次进程已退出，点击继续可恢复下载。";
                }
                tasks.put(t.id,t);
                if(t.background&&t.externalId!=null&&!t.externalId.isEmpty()&&isTerminal(t))terminalPending.add(t.id);
            }
            for(DownloadTask t:tasks.values())if(t.cancelPending)scheduleCleanup(t);
        }catch(IOException e){persistenceError="下载记录不可读，原记录已保留。请勿清除应用数据。";}
    }
    public static void open(Context c) {
        Intent i=new Intent().setClassName(c,"cn.jianapp.DownloaderActivity");
        if(!(c instanceof Activity))i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);c.startActivity(i);
    }

    public static void openSettings(Activity activity) {
        activity.startActivity(new Intent(activity, cn.jianapp.DownloadSettingsActivity.class));
    }
    public synchronized String storageError(){return persistenceError;}
    @FunctionalInterface
    public interface TaskUpdateListener {
        /** Runs on a serial worker after Downloads releases its lock. Never receives credentials. */
        void onTaskUpdate(String externalId,TaskUpdate update);
    }
    interface TerminalUpdateListener { boolean write(String externalId, TaskUpdate update); }
    synchronized void setTerminalUpdateListener(TerminalUpdateListener listener){terminalListener=listener;flushBackgroundResults();}
    private static boolean isTerminal(DownloadTask t){
        return t.state==DownloadTask.State.COMPLETED||t.state==DownloadTask.State.FAILED
                ||t.state==DownloadTask.State.CANCELLED&&!t.cancelPending;
    }
    private void flushBackgroundResults(){
        if(terminalListener==null)return;
        for(String id:terminalPending){
            if(!terminalWriting.add(id))continue;
            DownloadTask task=tasks.get(id);
            if(task==null){terminalWriting.remove(id);continue;}
            String external=task.externalId;
            TerminalUpdateListener listener=terminalListener;
            cleanup.execute(()->{
                boolean recorded=false;
                try{recorded=listener.write(external,DownloadCapabilityHandler.snapshot(this,id));}
                catch(RuntimeException ignored){/* The next job tick retries an uncommitted report. */}
                finally{synchronized(this){terminalWriting.remove(id);if(recorded){terminalPending.remove(id);terminalAcknowledged.add(id);}}}
            });
        }
    }
    synchronized TaskUpdate durableBackgroundResult(String externalId){
        if(!persistenceError.isEmpty())return null;
        for(DownloadTask task:tasks.values())if(task.background&&externalId.equals(task.externalId)&&isTerminal(task))
            return DownloadCapabilityHandler.snapshot(this,task.id);
        return null;
    }
    /** Install from Application after the host's task store is ready; null detaches it.
     * Replays recovered external tasks so a missed process-lifetime callback is reconciled.
     * Replacement drops queued old callbacks; an already dispatched callback may finish. */
    public synchronized void setTaskUpdateListener(TaskUpdateListener listener){
        taskUpdates.setListener(listener==null?null:listener::onTaskUpdate);
        if(listener!=null)publishTaskUpdates();
    }
    private void publishTaskUpdates(){
        for(DownloadTask task:tasks.values())if(task.externalId!=null&&!task.externalId.isEmpty()&&!(task.background&&isTerminal(task)))
            taskUpdates.publish(task.externalId,DownloadCapabilityHandler.snapshot(this,task.id));
    }
    private void publishPausedUpdates(){
        for(DownloadTask task:tasks.values())if(task.state==DownloadTask.State.PAUSED&&task.externalId!=null&&!task.externalId.isEmpty())
            taskUpdates.publish(task.externalId,DownloadCapabilityHandler.snapshot(this,task.id));
    }
    public synchronized List<DownloadTask> list() {
        List<DownloadTask> copy=new ArrayList<>();for(DownloadTask t:tasks.values())copy.add(t.copy());
        Collections.reverse(copy);return copy;
    }
    /** Reuse a newest-first display snapshot on idle ticks. Running rows still sample speed. */
    public synchronized List<DownloadTask> pollDisplay(List<DownloadTask> previous) {
        int index = tasks.size();
        if (previous.size() != index) return list();
        for (DownloadTask task : tasks.values()) {
            if (task.active() || !task.matchesSnapshot(previous.get(--index))) return list();
        }
        return previous;
    }
    public synchronized DownloadTask get(String id){DownloadTask t=tasks.get(id);return t==null?null:t.copy();}
    public synchronized DownloadTask findExternal(String id) {
        for(DownloadTask t:tasks.values())if(id.equals(t.externalId))return t.copy();return null;
    }
    public String enqueue(String url,String filename,Map<String,String> headers,boolean hls) {
        return enqueueAuthorized(null,url,filename,headers,hls);
    }
    public synchronized String enqueueAuthorized(String externalId,String url,String filename,Map<String,String> headers,boolean hls) {
        return enqueueAuthorized(externalId,url,filename,headers,hls,false,false);
    }
    synchronized String enqueueAuthorized(String externalId,String url,String filename,Map<String,String> headers,boolean hls,boolean publicOnly,boolean background) {
        if(!persistenceError.isEmpty())throw new IllegalArgumentException(persistenceError);
        if(background&&!publicOnly)throw new IllegalArgumentException("后台提交仅支持公开附件。");
        if(externalId!=null){DownloadTask prior=findExternal(externalId);if(prior!=null)return prior.id;}
        if(tasks.size()>=1000)throw new IllegalArgumentException("下载记录已达 1000 项，请先导出并整理下载文件。");
        URI uri;
        try{uri=new URI(url==null?"":url.trim());HttpTransport.validateHttpUri(uri);if(publicOnly)PublicAttachmentNetwork.validate(uri);}catch(Exception e){throw new IllegalArgumentException("请输入有效的 HTTP 或 HTTPS 地址。");}
        if(uri.toString().length()>32768)throw new IllegalArgumentException("下载地址过长。");
        Map<String,String> allowed=new LinkedHashMap<>();
        if(headers!=null)for(Map.Entry<String,String> e:headers.entrySet()) {
            String key=e.getKey(),value=e.getValue();String canonical;
            if("User-Agent".equalsIgnoreCase(key))canonical="User-Agent";
            else if("Referer".equalsIgnoreCase(key))canonical="Referer";
            else if("Cookie".equalsIgnoreCase(key))canonical="Cookie";
            else throw new IllegalArgumentException("仅支持授权的 UA、Referer、Cookie。");
            if(value==null||value.length()>16384||value.indexOf('\r')>=0||value.indexOf('\n')>=0||value.indexOf('\0')>=0)
                throw new IllegalArgumentException("请求信息格式无效。");
            if(!value.isEmpty())allowed.put(canonical,value);
        }
        DownloadTask t=new DownloadTask();t.id=UUID.randomUUID().toString();t.externalId=externalId;
        t.source=uri.toString();t.requestedName=filename==null?"":filename.trim();
        t.name=safeName(t.requestedName.isEmpty()?lastName(uri):t.requestedName);
        t.publicOnly=publicOnly;t.background=background;
        if(publicOnly&&(hls||!allowed.isEmpty()))throw new IllegalArgumentException("公开附件不支持请求凭据或 HLS。");
        t.headers.putAll(allowed);t.hls=!publicOnly&&(hls||uri.getPath()!=null&&uri.getPath().toLowerCase(Locale.ROOT).endsWith(".m3u8"));
        Uri destination = DownloadDestination.current(context);
        if (destination != null && t.hls) throw new IllegalArgumentException("所选文件夹暂不支持 HLS 下载。请在下载设置切换到应用内下载。");
        t.destination = destination == null ? "" : destination.toString();
        t.created=System.currentTimeMillis();
        // Job callbacks use this same monitor, so the OS can accept the wakeup before the queue commit.
        if(background&&!wakeBackground()){
            t.state=DownloadTask.State.FAILED;t.error="系统未接受后台调度，请稍后重试。";
        }
        tasks.put(t.id,t);
        try{store.write(tasks.values());}catch(IOException e){tasks.remove(t.id);throw new IllegalArgumentException("下载任务未保存，请检查剩余空间。");}
        if(!background)ensureService();
        else if(isTerminal(t)&&t.externalId!=null){terminalPending.add(t.id);flushBackgroundResults();}
        publishTaskUpdates();return t.id;
    }
    private boolean wakeBackground(){
        if(backgroundJobActive||backgroundJobScheduled)return true;
        return backgroundJobScheduled=PublicDownloadJob.schedule(context);
    }
    /** Must be called from a user-visible Activity, notification, or already running service. */
    public synchronized void ensureService() {
        if(!hasWork())return;
        try {context.startForegroundService(new Intent(context,DownloadService.class));}
        catch(RuntimeException e) {
            for(DownloadTask t:tasks.values())if(t.state==DownloadTask.State.QUEUED){t.state=DownloadTask.State.PAUSED;t.error="系统暂不允许后台启动，请回到下载页点击继续。";}
            persist();
        }
    }
    public synchronized void pause(String id) {
        DownloadTask t=tasks.get(id);if(t==null||!t.active()||t.cancelPending)return;
        t.state=DownloadTask.State.PAUSED;t.error="";stop(id);persist();
    }
    public synchronized void resume(String id) {
        DownloadTask t=tasks.get(id);if(t==null||t.cancelPending||t.state!=DownloadTask.State.PAUSED)return;
        if(!persistenceError.isEmpty())throw new IllegalStateException(persistenceError);
        t.state=DownloadTask.State.QUEUED;t.error="";persist();
        if(t.background){if(!wakeBackground()){t.state=DownloadTask.State.PAUSED;t.error="系统未接受后台调度。";persist();}}
        else ensureService();
    }
    public synchronized void retry(String id) {
        DownloadTask t=tasks.get(id);if(t==null||running.containsKey(id)||t.cancelPending||removing.contains(id))return;
        if(t.state!=DownloadTask.State.FAILED&&t.state!=DownloadTask.State.CANCELLED)return;
        if(t.source==null||t.source.isEmpty())throw new IllegalStateException("请重新输入下载链接。");
        if(!persistenceError.isEmpty())throw new IllegalStateException(persistenceError);
        if(t.externalId!=null&&!t.externalId.isEmpty()){
            if (!t.documentUri.isEmpty()) throw new IllegalStateException("请先删除未完成文件，再重新提交下载。");
            enqueueAuthorized(null,t.source,t.requestedName,new LinkedHashMap<>(t.headers),t.hls,t.publicOnly,t.background);return;
        }
        t.state=DownloadTask.State.QUEUED;t.error="";persist();
        if(t.background){if(!wakeBackground()){t.state=DownloadTask.State.PAUSED;t.error="系统未接受后台调度。";persist();}}
        else ensureService();
    }
    /** Explicit UI deletion only; active transfers/conversions must be stopped first. */
    public synchronized void remove(String id) {
        DownloadTask t=tasks.get(id);if(t==null)return;
        if(t.active()||running.containsKey(id)||conversions.containsKey(id)||t.cancelPending||cleaning.contains(id)||terminalPending.contains(id))throw new IllegalStateException("请先停止任务并等待记录保存。");
        if(!persistenceError.isEmpty())throw new IllegalStateException(persistenceError);
        if(!removing.add(id))return;t.error="正在删除本地下载文件…";
        cleanup.execute(()->{
            boolean erased=false;try{eraseTask(t);erased=true;}catch(IOException ignored){}
            synchronized(this){
                removing.remove(id);
                if(erased){tasks.remove(id);if(!persist()){tasks.put(id,t);t.state=DownloadTask.State.FAILED;t.error="文件已删除，但下载记录保存失败。";}
                    else {terminalAcknowledged.remove(id);taskUpdates.publish(t.externalId,new TaskUpdate(TaskState.CANCELLED,-1,ErrorCode.OK,"本地下载已删除。",t.id,null));}}
                else {t.error="文件删除未完成，请检查存储后重试。";persist();}
            }
        });
    }
    public synchronized void cancel(String id) {
        DownloadTask t=tasks.get(id);if(t==null||t.state==DownloadTask.State.COMPLETED&&(!t.hls||hasConverted(id))||t.state==DownloadTask.State.CANCELLED&&!t.cancelPending)return;
        t.cancelPending=true;t.state=DownloadTask.State.CANCELLED;t.error="已停止，正在清理临时文件…";
        if(!persist()){
            t.state=DownloadTask.State.PAUSED;t.error="停止意图未能保存，请释放空间后重开下载页。";stop(id);publishPausedUpdates();throw new IllegalStateException(t.error);
        }
        stop(id);
        AtomicBoolean conversion=conversions.get(id);if(conversion!=null)conversion.set(true);
        if(!running.containsKey(id)&&conversion==null)scheduleCleanup(t);
    }
    synchronized void pauseAll(String reason) {
        for(DownloadTask t:tasks.values())if(!t.background&&t.active()){t.state=DownloadTask.State.PAUSED;t.error=reason;stop(t.id);}persist();
    }
    private void stop(String id){DownloadEngine.Control c=running.get(id);if(c!=null)c.stop();}
    synchronized boolean hasWork(){return hasWork(false);}
    private boolean hasWork(boolean background){
        for(DownloadTask t:tasks.values())if(t.background==background&&(t.active()||running.containsKey(t.id)
                ||background&&cleaning.contains(t.id)))return true;
        return background&&!terminalPending.isEmpty();
    }
    synchronized void startBackgroundJob(){backgroundJobActive=true;backgroundJobScheduled=false;}
    synchronized boolean stopBackgroundJob(){
        backgroundJobActive=false;
        boolean changed=false;
        for(DownloadTask t:tasks.values())if(t.background&&t.state==DownloadTask.State.RUNNING){
            t.state=DownloadTask.State.QUEUED;t.error="等待系统继续下载。";stop(t.id);changed=true;
        }
        if(changed)persist();
        return backgroundJobScheduled=hasWork(true);
    }
    synchronized boolean backgroundTick(){
        pump(true);
        for(DownloadTask t:tasks.values())if(t.background&&t.active()&&t.externalId!=null)
            taskUpdates.publish(t.externalId,DownloadCapabilityHandler.snapshot(this,t.id));
        flushBackgroundResults();return hasWork(true);
    }
    synchronized boolean finishBackgroundIfIdle(Runnable finish){
        if(hasWork(true))return false;
        backgroundJobActive=false;backgroundJobScheduled=false;finish.run();return true;
    }
    synchronized void pump(){pump(false);}
    private void pump(boolean background) {
        if(background&&!backgroundJobActive)return;
        if(!persistenceError.isEmpty())return;
        for(DownloadTask t:tasks.values()){
            if(running.size()>=2)break;
            if(t.background!=background||t.state!=DownloadTask.State.QUEUED||running.containsKey(t.id)||t.cancelPending)continue;
            DownloadEngine.Control c=new DownloadEngine.Control(t.publicOnly);running.put(t.id,c);t.state=DownloadTask.State.RUNNING;t.everStarted=true;
            if(!persist()){running.remove(t.id);break;}
            workers.execute(()->perform(t,c));
        }
    }
    private void perform(DownloadTask t,DownloadEngine.Control control) {
        try {
            if (t.destination != null && !t.destination.isEmpty()) {
                performDocument(t, control);
                return;
            }
            File dir=taskDirectory(t.id);if(!dir.mkdirs()&&!dir.isDirectory())throw new IOException();
            DownloadEngine.Progress progress=(done,total)->{synchronized(this){t.done=done;t.total=total;}};
            File output;String name=t.name,mime="application/vnd.apple.mpegurl";long bytes;
            if(t.hls&&!t.publicOnly){output=HlsDownloader.download(URI.create(t.source),t.headers,dir,control,progress);bytes=t.done;}
            else {
                DownloadEngine.Result result=DownloadEngine.download(URI.create(t.source),t.headers,dir,control,progress);
                output=result.file;name=t.requestedName.isEmpty()?result.filename:t.requestedName;mime=result.mime;bytes=result.bytes;
                if(!t.publicOnly&&("application/vnd.apple.mpegurl".equals(mime)||"application/x-mpegurl".equals(mime)||"audio/mpegurl".equals(mime)||isPlaylist(output))){
                    synchronized(this){t.hls=true;if(!persist())throw new IOException();}
                    DownloadEngine.clean(dir);
                    output=HlsDownloader.download(URI.create(t.source),t.headers,dir,control,progress);bytes=t.done;mime="application/vnd.apple.mpegurl";
                }
                if("application/octet-stream".equals(mime)){String ext=MimeTypeMap.getFileExtensionFromUrl(name);String guessed=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));if(guessed!=null)mime=guessed;}
            }
            synchronized(this){
                control.check();t.name=uniqueName(safeName(name),t.id);t.mime=mime;t.resultPath=relative(output);
                t.done=bytes;t.total=bytes;t.state=DownloadTask.State.COMPLETED;t.error="";
                t.headers.clear();t.source="";
            }
        }catch(Exception e){synchronized(this){
            if(!t.cancelPending&&t.state!=DownloadTask.State.PAUSED&&t.state!=DownloadTask.State.QUEUED){t.state=DownloadTask.State.FAILED;t.error=error(e);}
        }}finally{synchronized(this){
            running.remove(t.id);if(t.cancelPending)scheduleCleanup(t);persist();pump(t.background);
        }}
    }

    private void performDocument(DownloadTask task, DownloadEngine.Control control) throws IOException {
        Uri tree = Uri.parse(task.destination);
        if (!DownloadDestination.canWrite(context, tree)) throw new DownloadException(DownloadException.Code.STORAGE, "directory grant unavailable");
        DocumentDownload.Result result = DocumentDownload.transfer(URI.create(task.source), task.headers, task.hls,
                new DocumentDownload.Target() {
                    @Override public android.os.ParcelFileDescriptor open(DocumentDownload.Metadata metadata) throws IOException {
                        if (task.documentUri.isEmpty()) {
                            String name = safeName(task.requestedName.isEmpty() ? metadata.name() : task.requestedName);
                            Uri created = DownloadDestination.create(context, tree, name, metadata.mime());
                            String actualName = safeName(DownloadDestination.name(context, created, name));
                            synchronized (Downloads.this) {
                                task.documentUri = created.toString();
                                task.name = actualName;
                                if (!persist()) {
                                    DownloadDestination.delete(context, task.documentUri);
                                    task.documentUri = "";
                                    throw new IOException();
                                }
                            }
                        }
                        return DocumentDownload.open(context.getContentResolver(), Uri.parse(task.documentUri));
                    }
                    @Override public String version() { return task.documentVersion; }
                    @Override public void recordVersion(String version) throws IOException {
                        synchronized (Downloads.this) {
                            control.check();
                            task.documentVersion = version;
                            if (!persist()) throw new IOException();
                        }
                    }
                }, control, (done, total) -> { synchronized (this) { task.done = done; task.total = total; } });
        synchronized (this) {
            control.check();
            task.mime = result.mime();
            task.done = result.bytes();
            task.total = result.bytes();
            task.state = DownloadTask.State.COMPLETED;
            task.error = "";
            task.headers.clear();
            task.source = "";
            task.documentVersion = "";
        }
    }
    private String error(Exception e) {
        if(e instanceof DownloadException){DownloadException.Code c=((DownloadException)e).code();switch(c){
            case OUT_OF_SPACE:return "可用空间不足，请释放空间后重试。";
            case RESOURCE_CHANGED:return "服务器文件已变化，请检查链接后重试。";
            case HTTP_STATUS:return "服务器拒绝请求或链接已过期，请检查下载地址与授权。";
            case INSECURE_REDIRECT:return "已拒绝 HTTPS 跳转到不安全的 HTTP 地址。";
            case INVALID_HEADER:case INVALID_SOURCE:return e.getMessage().contains("HLS requires separate storage")
                    ? "所选文件夹暂不支持 HLS，请切换到应用内下载后新建任务。" : "下载地址或授权信息无效。";
            case SIZE_MISMATCH:case MALFORMED_RESPONSE:return "服务器返回的数据不完整或范围无效，请重试。";
            case STORAGE:return "无法写入下载文件，请检查手机存储。";
            default:return "网络连接中断，请检查网络后重试。";
        }}
        // Never expose exception messages: framework failures can contain signed URLs or headers.
        return "下载失败。请检查网络、剩余空间及资源是否为完整未加密的下载文件。";
    }
    private static boolean isPlaylist(File file)throws IOException {
        if(file.length()>2*1024*1024)return false;
        try(InputStream input=new FileInputStream(file)){
            byte[] prefix=new byte[32];int count=input.read(prefix);
            return count>0&&new String(prefix,0,count,java.nio.charset.StandardCharsets.UTF_8).replace("\uFEFF","").trim().startsWith("#EXTM3U");
        }
    }
    private boolean persist() {
        if(!persistenceError.isEmpty()){publishPausedUpdates();return false;}
        try{store.write(tasks.values());
            for(DownloadTask t:tasks.values())if(t.background&&t.externalId!=null&&isTerminal(t)&&!terminalAcknowledged.contains(t.id))terminalPending.add(t.id);
            publishTaskUpdates();flushBackgroundResults();return true;}catch(IOException e){
            persistenceError="下载记录保存失败。请释放空间并重新打开应用。";
            for(DownloadTask t:tasks.values())if(t.active()){t.state=DownloadTask.State.PAUSED;t.error=persistenceError;stop(t.id);}publishPausedUpdates();return false;
        }
    }
    private void scheduleCleanup(DownloadTask t){
        if(!cleaning.add(t.id))return;
        cleanup.execute(()->{
            boolean erased=false;try{eraseTask(t);erased=true;}catch(IOException ignored){}
            synchronized(this){
                cleaning.remove(t.id);t.state=DownloadTask.State.CANCELLED;
                if(erased){t.cancelPending=false;t.error="";t.done=0;t.total=-1;t.resultPath=null;t.documentUri="";t.documentVersion="";}
                else {t.error="下载已停止，临时文件未清理完；重新打开应用将重试清理。";
                    if(t.background){t.cancelPending=false;t.state=DownloadTask.State.FAILED;}}
                persist();
            }
        });
    }
    private File taskDirectory(String id) throws IOException {
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IOException();
        File dir=new File(root,id).getCanonicalFile();if(!dir.getParentFile().equals(root.getCanonicalFile()))throw new IOException();return dir;
    }
    private void eraseTask(DownloadTask task) throws IOException {
        DownloadDestination.delete(context, task.documentUri);
        File dir=taskDirectory(task.id);eraseWithin(dir,dir);
    }
    private void eraseWithin(File base,File item) throws IOException {
        if(!item.exists())return;
        if(!item.getCanonicalPath().equals(base.getCanonicalPath())&&!item.getCanonicalPath().startsWith(base.getCanonicalPath()+File.separator))throw new IOException();
        if(Files.isSymbolicLink(item.toPath()))throw new IOException();
        if(item.isDirectory()){File[] children=item.listFiles();if(children==null)throw new IOException();for(File f:children)eraseWithin(base,f);}
        if(!item.delete())throw new IOException();
    }
    private String relative(File f)throws IOException {
        String parent=root.getCanonicalPath()+File.separator,path=f.getCanonicalPath();if(!path.startsWith(parent))throw new IOException();return path.substring(parent.length());
    }
    public synchronized File resultFile(String id) throws IOException {
        DownloadTask t=tasks.get(id);if(t==null||t.state!=DownloadTask.State.COMPLETED)throw new FileNotFoundException();
        String path=t.convertedPath!=null&&!t.convertedPath.isEmpty()?t.convertedPath:t.resultPath;
        if(path==null||path.isEmpty())throw new FileNotFoundException();
        File file=new File(root,path).getCanonicalFile();
        if(!file.getPath().startsWith(taskDirectory(id).getPath()+File.separator)||!file.isFile())throw new FileNotFoundException();return file;
    }
    public synchronized android.os.ParcelFileDescriptor openResultDescriptor(String id) throws IOException {
        DownloadTask task = requireCompleted(id);
        if (task.documentUri.isEmpty()) return android.os.ParcelFileDescriptor.open(resultFile(id), android.os.ParcelFileDescriptor.MODE_READ_ONLY);
        android.os.ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(Uri.parse(task.documentUri), "r");
        if (descriptor == null) throw new FileNotFoundException();
        return descriptor;
    }
    public synchronized long resultSize(String id) throws IOException {
        DownloadTask task = requireCompleted(id);
        if (task.documentUri.isEmpty()) return resultFile(id).length();
        try (android.os.ParcelFileDescriptor descriptor = openResultDescriptor(id)) {
            long size = descriptor.getStatSize();
            return size < 0 ? task.total : size;
        } catch (SecurityException denied) { throw new FileNotFoundException("文件夹授权已失效"); }
    }
    private DownloadTask requireCompleted(String id) throws FileNotFoundException {
        DownloadTask task = tasks.get(id);
        if (task == null || task.state != DownloadTask.State.COMPLETED || removing.contains(id)) throw new FileNotFoundException();
        return task;
    }
    public synchronized File hlsPlaylist(String id)throws IOException {
        DownloadTask t=tasks.get(id);if(t==null||!t.hls||t.state!=DownloadTask.State.COMPLETED)throw new FileNotFoundException();
        return new File(taskDirectory(id),"hls/index.m3u8");
    }
    public synchronized File conversionDirectory(String id)throws IOException{return new File(taskDirectory(id),"conversion");}
    public synchronized void beginConversion(String id,AtomicBoolean cancelled)throws IOException {
        DownloadTask t=tasks.get(id);if(t==null||!t.hls||t.state!=DownloadTask.State.COMPLETED||conversions.containsKey(id)||removing.contains(id))throw new IOException();
        conversions.put(id,cancelled);
    }
    public synchronized void endConversion(String id){conversions.remove(id);DownloadTask t=tasks.get(id);if(t!=null&&t.cancelPending)scheduleCleanup(t);}
    public synchronized void converted(String id,File file)throws IOException {
        DownloadTask t=tasks.get(id);if(t==null||!t.hls||t.cancelPending||t.state!=DownloadTask.State.COMPLETED||!file.isFile()||!file.getCanonicalFile().equals(new File(conversionDirectory(id),"output.mp4").getCanonicalFile()))throw new IOException();
        String previous=t.convertedPath;t.convertedPath=relative(file);
        if(!persist()){t.convertedPath=previous;throw new IOException();}
    }
    public synchronized boolean hasConverted(String id){DownloadTask t=tasks.get(id);return t!=null&&t.convertedPath!=null&&!t.convertedPath.isEmpty();}
    public synchronized String resultName(String id){DownloadTask t=tasks.get(id);if(t==null)return "download";return hasConverted(id)?t.name.replaceFirst("(?i)\\.m3u8$","")+".mp4":t.name;}
    public synchronized String resultMime(String id){DownloadTask t=tasks.get(id);return hasConverted(id)?"video/mp4":t==null?"application/octet-stream":t.mime;}
    public Uri resultUri(String id){return new Uri.Builder().scheme("content").authority(context.getPackageName()+".downloads").appendPath(id).appendPath("result").build();}
    public void openResult(Activity activity,String id) {
        try {resultSize(id);Uri uri=resultUri(id);Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,resultMime(id)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri("下载文件",uri));activity.startActivity(i);
        }catch(Exception e){Toast.makeText(activity,"未找到可打开此文件的应用，或文件已不可用。",Toast.LENGTH_LONG).show();}
    }
    public void exportResult(Activity activity,String id) {
        DownloadTask task = get(id);
        if (task == null || task.inSelectedFolder) return;
        if(task.hls&&!hasConverted(id)){Toast.makeText(activity,"请先转为 MP4，再另存到所选位置。",Toast.LENGTH_LONG).show();convertHls(activity,id);return;}
        activity.startActivity(new Intent().setClassName(context,"cn.jianapp.DownloadExportActivity").putExtra("taskId",id));
    }
    public void convertHls(Activity activity,String id){activity.startActivity(new Intent().setClassName(context,"cn.jianapp.DownloadHlsActivity").putExtra("taskId",id));}
    private String uniqueName(String original,String id){String candidate=original;int suffix=1;while(nameUsed(candidate,id)){int dot=original.lastIndexOf('.');candidate=(dot>0?original.substring(0,dot):original)+" ("+(suffix++)+")"+(dot>0?original.substring(dot):"");}return candidate;}
    private boolean nameUsed(String name,String id){for(DownloadTask t:tasks.values())if(!id.equals(t.id)&&t.state==DownloadTask.State.COMPLETED&&name.equalsIgnoreCase(t.name))return true;return false;}
    private static String lastName(URI uri){String p=uri.getPath();return p==null||p.endsWith("/")?"download":p.substring(p.lastIndexOf('/')+1);}
    private static String safeName(String value){String n=value==null?"":value.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*\\u202a-\\u202e\\u2066-\\u2069]","_").trim();if(n.isEmpty()||n.equals(".")||n.equals(".."))n="download";return n.length()>160?n.substring(0,160):n;}
}
