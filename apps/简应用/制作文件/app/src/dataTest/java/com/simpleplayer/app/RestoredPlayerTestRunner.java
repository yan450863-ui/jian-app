package com.simpleplayer.app;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.lang.reflect.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import androidx.media3.ui.PlayerView;

/** Actual decoding and controls of the restored player, inside the modular host. */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public final class RestoredPlayerTestRunner extends Instrumentation {
 private volatile PlayerActivity current;private final StringBuilder log=new StringBuilder();
 private Bundle arguments;private PlayerTestFixture fixture;private Activity testHome;
 private final java.util.List<Activity> opened=new java.util.ArrayList<>();
 private Application.ActivityLifecycleCallbacks lifecycle;
 private boolean directEntrySeen;
 public void onCreate(Bundle b){super.onCreate(b);arguments=b==null?new Bundle():b;start();}
 private void check(boolean ok,String text){if(!ok)throw new AssertionError(text);log.append("PASS ").append(text).append('\n');Bundle b=new Bundle();b.putString("stream","PASS "+text+"\n");sendStatus(0,b);}
 private Object field(Object object,String name){try{Field f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);}catch(Exception e){throw new RuntimeException(e);}}
 private void invoke(String name,Class<?>[] types,Object...args){try{Method m=PlayerActivity.class.getDeclaredMethod(name,types);m.setAccessible(true);m.invoke(current,args);}catch(Exception e){throw new RuntimeException(e);}}
 private void call(String name){invoke(name,new Class<?>[0]);}
 private MediaView media(){return (MediaView)field(current,"video");}
 private boolean bool(String name){return (Boolean)field(current,name);}
 private void ui(Runnable r){runOnMainSync(r);waitForIdleSync();}
 private void await(BooleanSupplier condition,String message){long end=SystemClock.elapsedRealtime()+25000;AtomicBoolean ok=new AtomicBoolean();do{ui(()->ok.set(condition.getAsBoolean()));if(ok.get())return;SystemClock.sleep(100);}while(SystemClock.elapsedRealtime()<end);throw new AssertionError(message);}
 private String texts(View view){StringBuilder s=new StringBuilder();if(view instanceof TextView)s.append(((TextView)view).getText()).append('\n');if(view instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)view;for(int i=0;i<g.getChildCount();i++)s.append(texts(g.getChildAt(i)));}return s.toString();}
 private View described(View view,String description){if(description.contentEquals(view.getContentDescription()==null?"":view.getContentDescription()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View match=described(group.getChildAt(i),description);if(match!=null)return match;}}return null;}
 private void iconControl(View view,String description,String name){float density=current.getResources().getDisplayMetrics().density;check(view.getWidth()>=Math.round(48*density)&&view.getHeight()>=Math.round(48*density),name+" has 48dp touch target");check(description.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())&&view.isClickable(),name+" accessible action");check(view instanceof ImageView?((ImageView)view).getDrawable()!=null:view.getForeground()!=null,name+" uses drawable icon");}
 private void screenshot(String name)throws Exception{if(!"true".equals(arguments.getString("screenshots")))return;java.io.File folder=new java.io.File(getTargetContext().getFilesDir(),"player-test-evidence");folder.mkdirs();try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(folder,fixture.id()+"-"+name))){getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);}}
 private void musicLibraryUi()throws Exception{
  Context c=getTargetContext();java.io.File index=new java.io.File(c.getFilesDir(),"music_library.json"),fixture=new java.io.File(this.fixture.directory(),"player-ui-silence.wav");byte[] previous=index.isFile()?java.nio.file.Files.readAllBytes(index.toPath()):null;Activity library=null;
  try{
   int bytes=31*8000*2;java.nio.ByteBuffer header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);header.put("RIFF".getBytes("US-ASCII")).putInt(36+bytes).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16).put("data".getBytes("US-ASCII")).putInt(bytes);
   try(java.io.FileOutputStream out=new java.io.FileOutputStream(fixture)){out.write(header.array());byte[] silence=new byte[16000];for(int i=0;i<31;i++)out.write(silence);}
   org.json.JSONArray tracks=new org.json.JSONArray();String[] names={"晨间随想","本地测试 · 较长的音乐标题显示效果","夜晚的阅读时光"};
   for(String name:names)tracks.put(new org.json.JSONObject().put("id",-1).put("title",name).put("artist","离线合成音频").put("duration",31000).put("uri",Uri.fromFile(fixture).toString()).put("source","ui-fixture"));
   java.nio.file.Files.write(index.toPath(),tracks.toString().getBytes("UTF-8"));
   library=startActivitySync(new Intent(c,MusicLibraryActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));Activity shown=library;
   ui(()->{ListView list=(ListView)field(shown,"list");check(list.getCount()==3,"local music list renders three fixture rows without scanning");check(texts(shown.getWindow().getDecorView()).contains("本机音乐"),"local music library title visible");});
   screenshot("music-library-ui-test.png");
   ui(()->((EditText)field(shown,"search")).setText("晨间"));ui(()->check(((ListView)field(shown,"list")).getCount()==1,"local music search remains available"));screenshot("music-library-search-ui-test.png");
  }finally{if(library!=null){Activity shown=library;ui(shown::finish);}if(previous==null)index.delete();else java.nio.file.Files.write(index.toPath(),previous);fixture.delete();}
 }
 public void onStart(){Bundle result=new Bundle();boolean passed=false;try{
  Context c=getTargetContext();check("cn.jianapp.offline".equals(c.getPackageName()),"original player runs in the single host");
  check("true".equals(arguments.getString("playerTest")),"dedicated synthetic test run explicitly enabled");
  ui(()->check(staticField(PlaybackService.class,"running")==null,"no existing playback service will be interrupted"));
  String restore=arguments.getString("restoreSnapshot");if(restore!=null){PlayerTestFixture.restore(c,restore);check(true,"interrupted test snapshot restored");passed=true;return;}
  fixture=new PlayerTestFixture(c);log.append("SNAPSHOT ").append(fixture.id()).append('\n');
  check(c.getSharedPreferences("simple_player_recent",0).edit().putString("uri","content://player-test.invalid/sentinel").putString("type","video/mp4").putInt("position",0).commit(),"recent playback sentinel written after snapshot");
  check(cn.jianapp.ModuleDataStore.installed(c,"player"),"player ZIP enabled");
  lifecycle=new Application.ActivityLifecycleCallbacks(){
   public void onActivityResumed(Activity a){if(a instanceof PlayerActivity)current=(PlayerActivity)a;}
   public void onActivityCreated(Activity a,Bundle b){String name=a.getClass().getName();if(name.equals("cn.jianapp.IncomingFileActivity$DirectPlay"))directEntrySeen=true;if(name.startsWith("com.simpleplayer.app.")||name.equals("cn.jianapp.PlayerEntryActivity")||name.equals("cn.jianapp.IncomingFileActivity$DirectPlay"))opened.add(a);}public void onActivityStarted(Activity a){}public void onActivityPaused(Activity a){}public void onActivityStopped(Activity a){}public void onActivitySaveInstanceState(Activity a,Bundle b){}public void onActivityDestroyed(Activity a){opened.remove(a);}
  };
  ui(()->((Application)c.getApplicationContext()).registerActivityLifecycleCallbacks(lifecycle));
  testHome=startActivitySync(new Intent().setClassName(c,"cn.jianapp.HomeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
  check(c.getSharedPreferences("video_playback",0).edit().putBoolean("migrated",true).putBoolean("fitDefaultApplied",true).putBoolean("backgroundPlay",false).putFloat("normalSpeed",1f).putFloat("holdSpeed",2f).putInt("jumpSeconds",10).putInt("aspectMode",1).commit(),"deterministic video settings written after durable snapshot");
  if("true".equals(arguments.getString("directEntryOnly"))){directEntryRegression();passed=true;return;}
  if("true".equals(arguments.getString("autoplayOnly"))){autoplayIntentRegression();passed=true;return;}
  Uri movie=Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4");
  Intent open=new Intent(Intent.ACTION_VIEW).setClass(c,PlayerActivity.class).setDataAndType(movie,"video/mp4").putExtra("origin-test","keep").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);
  open.setClipData(ClipData.newRawUri("fixture",movie));startActivitySync(open);
  await(()->current!=null&&bool("ready")&&current.getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE,"landscape video ready");
  SystemClock.sleep(700);await(()->bool("ready"),"rotation ready");
  assertPlaybackAdvances("fresh external video automatically plays");
  ui(()->{check(media().getDuration()>15000&&media().getVideoWidth()>0,"content URI decoded with picture and duration");call("togglePlayback");});
  await(()->!media().isPlaying(),"pause settled");
  ui(()->{
   check(!bool("shouldPlay"),"pause works");
   check(((Intent)field(current,"sourceIntent")).getClipData()!=null,"source URI grant preserved after rotation");
   for(int mode=0;mode<5;mode++){invoke("selectAspect",new Class<?>[]{int.class},mode);check((Integer)field(current,"aspectMode")==mode,"aspect mode "+mode);}
   invoke("selectAspect",new Class<?>[]{int.class},1);
   check(((PlayerView)field(media(),"view")).getResizeMode()==androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,"complete picture mode");
   media().seekTo(3000);media().setSpeed(1.5f);
  });
  SystemClock.sleep(350);
  ui(()->check(Math.abs(((androidx.media3.session.MediaController)field(media(),"engine")).getPlaybackParameters().speed-1.5f)<.01f,"actual decoder speed 1.5x"));
  ui(()->{check(Math.abs(media().getCurrentPosition()-3000)<200,"seek preserves exact position");invoke("jump",new Class<?>[]{int.class},1);});
  SystemClock.sleep(300);ui(()->{check(Math.abs(media().getCurrentPosition()-13000)<300,"configurable forward jump");check(!bool("shouldPlay"),"jump preserves pause");
   ZoomState zoom=(ZoomState)field(current,"zoom");zoom.scale=2;call("applyZoom");check(((View)field(current,"resetButton")).getVisibility()==View.VISIBLE,"zoom exposes reset");zoom.reset();call("applyZoom");
   invoke("showControls",new Class<?>[]{boolean.class},true);
   check(((View)field(current,"centerControls")).getVisibility()==View.VISIBLE,"center playback controls shown");
   check(((View)field(current,"openButton")).getVisibility()==View.VISIBLE,"bottom file shortcut shown");
   iconControl((View)field(current,"centerPlayButton"),"播放","paused center control");
   iconControl((View)field(current,"openButton"),"选择其他视频","video file shortcut");
   iconControl((View)field(current,"aspectButton"),"播放比例","video aspect shortcut");
   iconControl(((ViewGroup)field(current,"topBar")).getChildAt(0),"返回","player back control");
   invoke("showMenu",new Class<?>[]{View.class},(View)field(current,"topBar"));
   PopupWindow menu=(PopupWindow)field(current,"optionsPopup");String text=texts(menu.getContentView());check(text.contains("长按倍数")&&text.contains("打开文件所在位置")&&text.contains("后台播放")&&text.contains("双击跳转"),"original advanced controls retained");
   check(described(menu.getContentView(),"关闭播放设置")!=null,"player settings exposes close action");
  });
  screenshot("restored-player-menu-test.png");
  ui(()->{PopupWindow menu=(PopupWindow)field(current,"optionsPopup");View close=described(menu.getContentView(),"关闭播放设置");iconControl(close,"关闭播放设置","player settings close");close.performClick();check(field(current,"optionsPopup")==null,"player settings close works");});
  screenshot("restored-player-test.png");
  ui(()->invoke("beginHold",new Class<?>[]{int.class},PlaybackRules.RIGHT));
  await(()->Math.abs(((androidx.media3.session.MediaController)field(media(),"engine")).getPlaybackParameters().speed-2f)<.01f,"right hold acceleration");
  ui(()->{check(bool("beforeHoldPlaying")==false,"hold remembers paused state");invoke("finishHold",new Class<?>[]{boolean.class},true);});
  await(()->!media().isPlaying(),"release hold restores pause");
  ui(()->{check(!bool("shouldPlay"),"long-press release retains original pause");media().seekTo(12000);invoke("beginHold",new Class<?>[]{int.class},PlaybackRules.LEFT);});
  SystemClock.sleep(800);ui(()->{check(media().getCurrentPosition()<11500,"left hold rewinds video");invoke("finishHold",new Class<?>[]{boolean.class},true);});
  ui(()->{media().seekTo(4500);invoke("chooseSpeed",new Class<?>[]{boolean.class},false);((PopupWindow)field(current,"optionsPopup")).dismiss();});
  PlayerActivity previous=current;ui(()->previous.finish());await(()->previous.isDestroyed(),"closed original player");
  int saved=c.getSharedPreferences("simple_player_recent",0).getInt("position",0);check(movie.toString().equals(c.getSharedPreferences("simple_player_recent",0).getString("uri",null))&&saved>=4200&&saved<=5000,"current fixture URI and exact last playback position saved");
  startActivitySync(new Intent(open).putExtra("resumeSavedPosition",true));await(()->current!=previous&&bool("ready"),"resume video");
  await(()->bool("ready")&&media().getCurrentPosition()>=saved-250,"saved position restored");
  ui(()->{check(media().getCurrentPosition()>=saved-250&&media().getCurrentPosition()<saved+2500,"continue last playback restores recorded position");current.finish();});
  await(()->staticField(PlaybackService.class,"running")==null,"non-background video releases its service after close");
  musicLibraryUi();
  autoplayIntentRegression();
  backgroundAndLeases();
  inputBoundaries();
  if("true".equals(arguments.getString("skipNetwork")))log.append("SKIP HTTP/HLS explicitly disabled; network not verified\n");else networkPlayback();
  passed=true;
 }catch(Throwable e){log.append("FAIL ").append(android.util.Log.getStackTraceString(e));}
 finally{
  boolean safeRestore=true;
  if(lifecycle!=null)try{releasePlayback("before data restore");await(()->noMediaReaders(),"metadata workers finish before data restore");}catch(Throwable cleanup){passed=false;safeRestore=false;log.append("CLEANUP FAIL ").append(cleanup).append('\n');}
  if(lifecycle!=null)try{ui(()->((Application)getTargetContext().getApplicationContext()).unregisterActivityLifecycleCallbacks(lifecycle));}catch(Throwable cleanup){passed=false;}
  if(testHome!=null)try{ui(testHome::finish);}catch(Throwable cleanup){passed=false;}
  if(fixture!=null && safeRestore)try{fixture.close();log.append("PASS player data snapshot restored\n");}catch(Throwable cleanup){passed=false;log.append("RESTORE FAIL snapshot retained: ").append(fixture.id()).append('\n');}
  else if(fixture!=null)log.append("SNAPSHOT RETAINED ").append(fixture.id()).append('\n');
  result.putString("stream",log.toString());finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
 }}

 private Object staticField(Class<?> type,String name){try{Field f=type.getDeclaredField(name);f.setAccessible(true);return f.get(null);}catch(Exception e){throw new RuntimeException(e);}}
 private void releasePlayback(String phase){
  try{
   await(()->{
    // Rotation can create another owned instance while the activity stack is closing.
    for(Activity page:new java.util.ArrayList<>(opened)){
     if(!page.isFinishing()&&!page.isDestroyed())page.finish();
    }
    return opened.isEmpty();
   },phase+": player pages did not finish");
   // An underlying page can reconnect in onStart while the top page finishes.
   ui(()->PlaybackService.stop(getTargetContext()));
   await(()->opened.isEmpty()&&staticField(PlaybackService.class,"running")==null
     &&!playerModuleInUse(),phase+": player service or module lease did not release");
  }catch(AssertionError timeout){
   AtomicReference<String> state=new AtomicReference<>();
   ui(()->{
    java.util.List<String> pages=new java.util.ArrayList<>();
    for(Activity page:opened)pages.add(page.getClass().getSimpleName()+"@"
      +Integer.toHexString(System.identityHashCode(page))+"(finishing="+page.isFinishing()
      +", destroyed="+page.isDestroyed()+", rotating="+page.isChangingConfigurations()+")");
    Object service=staticField(PlaybackService.class,"running");
    state.set("pages="+pages+", serviceRunning="+(service!=null)
      +", serviceReleased="+(service==null||Boolean.TRUE.equals(field(service,"released")))
      +", visiblePlayers="+staticField(PlaybackService.class,"visiblePlayers")
      +", moduleInUse="+playerModuleInUse());
   });
   throw new AssertionError(timeout.getMessage()+" ["+state.get()+"]",timeout);
  }
 }
 private boolean playerModuleInUse(){
  cn.jianapp.ModuleLifecycleGate gate=(cn.jianapp.ModuleLifecycleGate)staticField(cn.jianapp.ModuleRuntime.class,"lifecycle");
  return gate.isInUse("player");
 }
 private void assertPlaybackAdvances(String label){
  await(()->current!=null&&!current.isDestroyed()&&bool("ready")&&media().isPlaying()&&media().wantsPlay(),label+" actual Media3 isPlaying");
  AtomicInteger start=new AtomicInteger();ui(()->start.set(media().getCurrentPosition()));
  await(()->media().isPlaying()&&media().getCurrentPosition()>start.get()+500,label+" timeline advances");
  ui(()->check(media().isPlaying()&&media().wantsPlay()&&media().getCurrentPosition()>start.get()+500,label));
 }
 private void assertPausedStable(String label){
  await(()->bool("ready")&&!media().isPlaying()&&!media().wantsPlay(),label+" pause acknowledged");
  AtomicInteger start=new AtomicInteger();ui(()->start.set(media().getCurrentPosition()));
  long until=SystemClock.elapsedRealtime()+1000;
  do{ui(()->{if(media().isPlaying()||media().wantsPlay()||bool("shouldPlay")||Math.abs(media().getCurrentPosition()-start.get())>150)throw new AssertionError(label+" unexpectedly resumed");});SystemClock.sleep(75);}while(SystemClock.elapsedRealtime()<until);
  check(true,label);
 }
 private void pauseFromUserControl(){ui(()->{if(!media().wantsPlay())throw new AssertionError("expected playing before user pause");call("togglePlayback");});await(()->!media().wantsPlay()&&!media().isPlaying(),"manual pause acknowledged");}
 private void selectVideoResult(Uri uri){
  PlayerActivity previous=current;
  Intent selected=new Intent().setDataAndType(uri,"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
  selected.setClipData(ClipData.newRawUri("test video",uri));
  // Exercise the real ACTION_OPEN_DOCUMENT result branch without driving system picker UI.
  ui(()->invoke("onActivityResult",new Class<?>[]{int.class,int.class,Intent.class},71,Activity.RESULT_OK,selected));
  await(()->current!=null&&current!=previous&&bool("ready"),"new selected video page ready");
 }
 private void directEntryRegression()throws Exception{
  Context c=getTargetContext();
  for(String mime:new String[]{"video/mp4","audio/mpeg"}){
   Intent query=new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4"),mime)
     .addCategory(Intent.CATEGORY_DEFAULT).setPackage(c.getPackageName());
   java.util.List<android.content.pm.ResolveInfo> choices=c.getPackageManager().queryIntentActivities(query,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
   check(choices.size()==2&&choices.stream().anyMatch(r->r.activityInfo.name.equals("cn.jianapp.IncomingFileActivity$DirectPlay")&&"简应用·直接播放".contentEquals(r.loadLabel(c.getPackageManager()))),"external chooser has named direct playback and general actions for "+mime);
  }
  java.util.concurrent.BlockingQueue<Bundle> replies=new java.util.concurrent.LinkedBlockingQueue<>();
  ResultReceiver callback=new ResultReceiver(new Handler(Looper.getMainLooper())){protected void onReceiveResult(int code,Bundle b){replies.offer(b);}};
  Parcel p=Parcel.obtain();ResultReceiver remote;try{callback.writeToParcel(p,0);p.setDataPosition(0);remote=ResultReceiver.CREATOR.createFromParcel(p);}finally{p.recycle();}
  Intent external=new Intent().setClassName(getContext().getPackageName(),"cn.jianapp.IncomingFixtureGrantActivity")
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("operation","play").putExtra("run","a"+java.util.UUID.randomUUID().toString().replace("-",""))
    .putExtra("callback",remote);
  ui(()->c.startActivity(external));
  Bundle ready=replies.poll(15,java.util.concurrent.TimeUnit.SECONDS);
  check(ready!=null&&ready.getBoolean("ok")&&ready.getInt("fixtureUid")==getContext().getApplicationInfo().uid&&ready.getInt("fixtureUid")!=android.os.Process.myUid(),"direct playback opened by independent fixture UID with read-only media grant");
  await(()->directEntrySeen&&current!=null&&bool("ready"),"real DirectPlay entry reaches ready player");
  ui(()->check(media().getVideoWidth()>0&&media().getDuration()>3000,"external direct playback decodes real picture and duration"));
  assertPlaybackAdvances("external direct playback starts without a second file-action tap");
  await(()->opened.stream().noneMatch(a->a.getClass().getName().equals("cn.jianapp.IncomingFileActivity$DirectPlay")),"direct entry closes after successful handoff");
  screenshot("incoming-direct-play.png");
  releasePlayback("after direct entry");
  check(true,"direct entry releases playback service and module lease");
 }
 private void autoplayIntentRegression()throws Exception {
  Context c=getTargetContext();Uri first=Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4?autoplay=first");
   check(c.getSharedPreferences("video_playback",0).edit().putBoolean("backgroundPlay",false).putFloat("normalSpeed",1f).commit(),"autoplay cases keep background playback disabled");
   openMedia(first,"video/mp4",0,null);
   assertPlaybackAdvances("first user video opens with real advancing playback");
   await(()->bool("ready")&&current.getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE,"initial video automatic landscape settled");
   pauseFromUserControl();
   // Keep the user's explicit portrait selection during recreation, avoiding auto-orient racing the assertion.
   PlayerActivity beforeRotation=current;
   ui(()->{try{Field mode=PlayerActivity.class.getDeclaredField("orientationMode");mode.setAccessible(true);mode.setInt(current,1);}catch(Exception e){throw new RuntimeException(e);}invoke("requestOrientation",new Class<?>[]{boolean.class},false);});
   await(()->current!=beforeRotation&&bool("ready")&&current.getResources().getConfiguration().orientation==Configuration.ORIENTATION_PORTRAIT,"paused video rebuilt after actual rotation");
   assertPausedStable("manual pause survives rotation without advancing");
   Activity settings=startActivitySync(new Intent(c,PlayerSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   await(()->!bool("active"),"settings hides paused playback page");
   await(()->staticField(PlaybackService.class,"running")==null,"paused hidden session is released before settings return");
   ui(settings::finish);await(()->bool("active")&&bool("ready"),"paused page reconnected after settings return");
   assertPausedStable("manual pause survives settings return and service reconstruction");
   selectVideoResult(Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4?autoplay=second"));
   assertPlaybackAdvances("selecting another video overrides old pause and autoplays");
   pauseFromUserControl();
   selectVideoResult(Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4?autoplay=second"));
   assertPlaybackAdvances("explicitly selecting same video again autoplays");
   pauseFromUserControl();
   PlayerActivity existing=current;
   startActivitySync(PlayerInput.create(c,SourceLocation.receivedUri(existing.getIntent()),"video/mp4")
     .putExtra("resumeSession",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   await(()->current!=existing&&bool("ready"),"existing session reopen ready");
   assertPausedStable("resumeSession preserves user pause");
   PlayerActivity resumed=current;ui(resumed::finish);await(()->current==existing&&bool("active")&&bool("ready"),"underlying paused page restored");
   PlayerActivity old=current;
   Intent external=new Intent(Intent.ACTION_VIEW).setClassName(c,"cn.jianapp.PlayerEntryActivity").setDataAndType(first,"video/mp4")
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);
   external.setClipData(ClipData.newRawUri("external fixture",first));
   startActivitySync(external);await(()->current!=old&&bool("ready"),"host external handoff reached playback page");
   assertPlaybackAdvances("external ACTION_VIEW autoplays even after paused session");
   Activity background=startActivitySync(new Intent(c,PlayerSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   await(()->staticField(PlaybackService.class,"running")==null,"background-disabled playing session stops while settings visible");
   check(true,"background restriction still stops autoplay on page leave");
   ui(background::finish);await(()->bool("active")&&bool("ready"),"page returns after background restriction");
   assertPausedStable("returning from background restriction does not force play");
   releasePlayback("after autoplay cases");
   check(true,"autoplay cases release owned pages, service and module lease");
 }
 private boolean noMediaReaders(){for(Thread t:Thread.getAllStackTraces().keySet())if(t.isAlive()&&(t.getName().equals("music-lyrics")||t.getName().equals("video-metadata")))return false;return true;}
 private PlayerActivity openMedia(Uri uri,String mime,int position,String task){
  PlayerActivity old=current;Intent intent=PlayerInput.create(getTargetContext(),uri,mime).putExtra(PlayerInput.EXTRA_POSITION_MS,position).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  if(task!=null)intent.putExtra(PlayerInput.EXTRA_TASK_ID,task);
  startActivitySync(intent);await(()->current!=null&&current!=old&&bool("ready"),"media becomes ready");return current;
 }
 @SuppressWarnings("unchecked") private void backgroundAndLeases()throws Exception{
  Context c=getTargetContext();check(c.getSharedPreferences("video_playback",0).edit().putBoolean("backgroundPlay",true).commit(),"background playback explicitly enabled for fixture");
  String task=java.util.UUID.randomUUID().toString(),nextTask=java.util.UUID.randomUUID().toString();java.util.Set<String> released=java.util.Collections.synchronizedSet(new java.util.HashSet<>());
  java.util.function.Consumer<String> previous=(java.util.function.Consumer<String>)staticField(PlayerTaskLeases.class,"releaseListener");
  PlayerTaskLeases.setReleaseListener(id->{if(task.equals(id)||nextTask.equals(id))released.add(id);else previous.accept(id);});
  try{
   openMedia(Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4"),"video/mp4",3000,task);
   AtomicReference<Object> service=new AtomicReference<>(),engine=new AtomicReference<>(),lease=new AtomicReference<>();
   ui(()->{service.set(staticField(PlaybackService.class,"running"));engine.set(field(service.get(),"player"));lease.set(field(service.get(),"moduleLease"));check(PlaybackService.hasSession()&&task.equals(PlaybackService.activeTaskId()),"task attached to real service session");check(PlayerTaskLeases.isInUse(task)&&!released.contains(task),"input retained while playback consumes it");check(media().getCurrentPosition()>=2800,"content positionMs applied");});
   PlayerActivity page=current;ui(page::finish);await(page::isDestroyed,"test page destroyed while background playback remains");
   AtomicLong initial=new AtomicLong();ui(()->{check(PlaybackService.hasSession(),"explicit background survives page close");initial.set(((androidx.media3.exoplayer.ExoPlayer)engine.get()).getCurrentPosition());});
   await(()->((androidx.media3.exoplayer.ExoPlayer)engine.get()).getCurrentPosition()>initial.get()+400,"background decoder position continues");
   ui(()->{cn.jianapp.ModuleLifecycleGate gate=(cn.jianapp.ModuleLifecycleGate)staticField(cn.jianapp.ModuleRuntime.class,"lifecycle");cn.jianapp.ModuleLifecycleGate.Lease writer=gate.tryChange("player");if(writer!=null)writer.close();check(writer==null,"background service atomically blocks module mutation");check(!((Boolean)field(lease.get(),"closed")),"service module lease still open in background");});
   openMedia(Uri.parse("content://cn.jianapp.player.test.fixture/landscape.mp4"),"video/mp4",1000,nextTask);
   await(()->released.contains(task)&&!PlayerTaskLeases.isInUse(task),"old task released on media switch before service stop");
   ui(()->{check(service.get()==staticField(PlaybackService.class,"running")&&PlaybackService.hasSession(),"media switch retains same live service");check(PlayerTaskLeases.isInUse(nextTask)&&!released.contains(nextTask),"replacement task remains retained");current.finish();});
   await(()->current.isDestroyed(),"replacement page finishes before service stop");
   ui(()->PlaybackService.stop(c));
   await(()->staticField(PlaybackService.class,"running")==null,"explicit stop destroys real playback service");
   await(()->released.contains(nextTask)&&!PlayerTaskLeases.isInUse(nextTask),"replacement task input released after consumers stop");
   ui(()->{check(field(service.get(),"player")==null&&field(service.get(),"session")==null,"engine and session references released");check((Boolean)field(lease.get(),"closed"),"module lease closed only after service stop");cn.jianapp.ModuleLifecycleGate gate=(cn.jianapp.ModuleLifecycleGate)staticField(cn.jianapp.ModuleRuntime.class,"lifecycle");cn.jianapp.ModuleLifecycleGate.Lease writer=gate.tryChange("player");check(writer!=null,"module mutation admitted after all playback closes");writer.close();});
  }finally{try{ui(()->{if(current!=null&&!current.isDestroyed())current.finish();PlaybackService.stop(c);});await(()->staticField(PlaybackService.class,"running")==null,"background test service cleanup");}finally{PlayerTaskLeases.setReleaseListener(previous);c.getSharedPreferences("video_playback",0).edit().putBoolean("backgroundPlay",false).commit();}}
 }
 private void inputBoundaries(){
  reject(()->PlayerInput.positionMs(new Intent().putExtra("positionMs",2147483648L)),"position overflow rejected");
  reject(()->PlayerInput.positionMs(new Intent().putExtra("positionMs","-1")),"negative position rejected");
  reject(()->PlayerInput.create(getTargetContext(),Uri.parse("https://example.invalid/"),"text/html"),"non-media MIME rejected");
  check("application/x-mpegURL".equals(PlayerInputRules.mime("application/vnd.apple.mpegurl")),"HLS MIME normalized");
 }
 private void reject(Runnable action,String label){boolean rejected=false;try{action.run();}catch(IllegalArgumentException expected){rejected=true;}check(rejected,label);}
 private void networkPlayback()throws Exception{
  String base=arguments.getString("httpBase","http://127.0.0.1:18763");
  java.net.URI address=java.net.URI.create(base);check("http".equals(address.getScheme())&&("127.0.0.1".equals(address.getHost())||"10.0.2.2".equals(address.getHost()))&&address.getRawUserInfo()==null,"network fixture restricted to local test endpoint");
  java.net.HttpURLConnection probe=(java.net.HttpURLConnection)new java.net.URL(base+"/video").openConnection();probe.setRequestMethod("HEAD");probe.setConnectTimeout(3000);probe.setReadTimeout(3000);try{check(probe.getResponseCode()==200&&"v1".equals(probe.getHeaderField("X-Jian-Player-Fixture")),"dedicated HTTP fixture identity verified");}finally{probe.disconnect();}
  String[][] samples={{"/video","video/mp4"},{"/hls/ts/stream","application/vnd.apple.mpegurl"},{"/hls/fmp4/index.m3u8","application/x-mpegurl"},{"/hls/range/index.m3u8","application/x-mpegurl"}};
  for(String[] sample:samples){
   openMedia(Uri.parse(base+sample[0]),sample[1],1000,null);
   await(()->media().getVideoWidth()>0&&media().getDuration()>3000&&media().getCurrentPosition()>=900,"network video size and position published before pause");
   ui(()->media().pause());await(()->!media().isPlaying(),"network fixture pause settled");
   ui(()->{check(media().getVideoWidth()>0&&media().getDuration()>3000,"HTTP media decoded: "+sample[0]);check(media().getCurrentPosition()>=900&&media().getCurrentPosition()<media().getDuration(),"network positionMs honored: "+sample[0]);Object service=staticField(PlaybackService.class,"running");androidx.media3.common.MediaItem item=((androidx.media3.exoplayer.ExoPlayer)field(service,"player")).getCurrentMediaItem();check(item!=null&&item.localConfiguration!=null&&PlayerInputRules.mime(sample[1]).equals(item.localConfiguration.mimeType),"MIME reaches real service Media3 item");current.finish();});
   await(()->staticField(PlaybackService.class,"running")==null,"network fixture stops and releases service");
  }
 }
}
