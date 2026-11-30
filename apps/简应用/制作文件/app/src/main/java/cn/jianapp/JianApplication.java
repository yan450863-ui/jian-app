package cn.jianapp;
import android.app.*;import android.os.*;
public final class JianApplication extends Application implements Application.ActivityLifecycleCallbacks {
 private final java.util.concurrent.ExecutorService inputCleanup=java.util.concurrent.Executors.newSingleThreadExecutor();
 @Override public void onCreate(){super.onCreate();ModuleRuntime.init(this);if(mainProcess()){ModuleDataStore.pruneInterruptedImports(this);EcosystemModules.initialize(this);EcosystemModules.recoverConsumerReleases(this);ModuleRuntime.setTaskInputReleaser(taskId->inputCleanup.execute(()->{try{EcosystemModules.consumerReleased(this,taskId);}catch(RuntimeException ignored){}}));}registerActivityLifecycleCallbacks(this);}
 private boolean mainProcess(){if(Build.VERSION.SDK_INT>=28)return getPackageName().equals(Application.getProcessName());ActivityManager manager=(ActivityManager)getSystemService(ACTIVITY_SERVICE);java.util.List<ActivityManager.RunningAppProcessInfo> all=manager.getRunningAppProcesses();if(all!=null)for(ActivityManager.RunningAppProcessInfo p:all)if(p.pid==android.os.Process.myPid())return getPackageName().equals(p.processName);return false;}
 public void onActivityCreated(Activity a,Bundle b){String id=ModuleRuntime.feature(a);if(id!=null)ModuleRuntime.enter(id);ModulePageContribution.created(a);}
 public void onActivityDestroyed(Activity a){String id=ModuleRuntime.feature(a);if(id!=null)ModuleRuntime.leave(id);if(a.isFinishing()&&!a.isChangingConfigurations()&&a.getClass().getName().equals("cn.jianapp.FileViewerActivity"))ModuleRuntime.releaseTaskInput(a.getIntent().getStringExtra("cn.jianapp.ecosystem.TASK_ID"));}
 public void onActivityStarted(Activity a){HomeUsage.started();}public void onActivityResumed(Activity a){HomeUsage.opened(a);}public void onActivityPaused(Activity a){}public void onActivityStopped(Activity a){HomeUsage.stopped(a);}public void onActivitySaveInstanceState(Activity a,Bundle b){}
}
