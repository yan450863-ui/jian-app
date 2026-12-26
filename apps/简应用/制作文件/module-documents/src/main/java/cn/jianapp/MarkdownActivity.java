package cn.jianapp;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.print.*;
import android.util.AtomicFile;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.webkit.*;
import android.widget.*;
import cn.jianapp.contract.android.EcosystemModelClient;
import org.json.*;
import org.commonmark.node.*;
import org.commonmark.parser.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Offline, tabbed document workspace. No external document replaces another draft. */
public final class MarkdownActivity extends Activity {
 private static final int OPEN=81,SAVE_AS=82,MODEL_RESULT=83,MAX_TABS=20;
 private static final int DOCUMENT_INK=JianV3.DOCUMENT_INK,DOCUMENT_FILL=JianV3.DOCUMENT_FILL;
 // Markdown editing reuses the host's established purple accent family.
 private static final int EDIT_INK=JianV3.VIDEO_INK,EDIT_FILL=JianV3.VIDEO_FILL;
 public static final String ACTION_NEW_DOCUMENT="cn.jianapp.action.NEW_MARKDOWN_DOCUMENT";
 public static final String EXTRA_TASK_ID="cn.jianapp.ecosystem.TASK_ID";
 public static final String MIN_DOCUMENT_PACK_VERSION="0.4.0";
 private static final String EXTRA_NEW_DRAFT="cn.jianapp.documents.NEW_DRAFT";
 private static final int MAX_NEW_NAME=100,MAX_INTERNAL_DRAFTS=32;
 private static final long INTERNAL_DRAFT_TTL_MS=120000L;
 private static final String ORIGIN="https://appassets.androidplatform.net/";
 private static final Map<String,InternalDraft> internalDrafts=Collections.synchronizedMap(new LinkedHashMap<>());
 private WorkspaceSession session;
 private ExecutorService io;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final Map<Integer,Consumer<String>> snapshots=new HashMap<>();
 private ArrayList<DocumentTab> tabs;
 private ArrayDeque<Intent> incomingQueue;
 private final ArrayList<HeadingItem> headings=new ArrayList<>();
 private final Set<String> collapsed=new HashSet<>();
 private Set<String> heldTaskIds;
 private Set<String> releasedTaskIds;
 private DocumentTab current;
 private int requestId,revision,headingLevel;
 private boolean formatBold,formatItalic,formatList,canUndo,canRedo;
 private String tabSignature="",panelKind="";
 private String markdown="",filename="未命名.md",token=UUID.randomUUID().toString(),selectedHeading="";
 private Uri document;
 private String modelRequestId;
 private boolean selectingForModel,foreground;
 private boolean dirty,busy,ready,sourceMode,webLoaded,outlineOpen,wide,exitAfterSave,closeAfterSave,packRejected,retainedSession,failureReported,exitSnapshotRequested;
 private AtomicFile workspace;
 private WebView editor;
 private TextView title,status,searchCount;
 private String statusError;
 private ConsoleDiagnostic consoleDiagnostic;
 private int consoleErrorCount;
 private ImageButton save,outlineAction,moreAction;
 private LinearLayout tabStrip,formatTools,outlineRows,outlinePanel,toolPanel,searchBar;
 private ScrollView toolPanelContainer;
 private EditText searchInput;
 private final Map<String,View> formatButtons=new HashMap<>();
 private HorizontalScrollView tabScroll;
 private FrameLayout body;
 private View scrim;
 private final Runnable persist=this::persistWorkspace;
 private final Runnable refreshSourceOutline=this::requestOutline;
 private static final class InternalDraft {final String name,text,taskId;final long createdAt;
  InternalDraft(String name,String text,String taskId){this.name=name;this.text=text;this.taskId=taskId;createdAt=SystemClock.elapsedRealtime();}}
 private static final class DocumentTab {
  String id=UUID.randomUUID().toString(),text="",name="未命名.md",taskId;Uri uri;boolean dirty;JSONObject view=new JSONObject();
 }
 private static final class PendingLoad {
  static final int WAITING=0,READING=1,READY=2,FAILED=3;
  final String id=UUID.randomUUID().toString();final Uri uri;final String taskId;
  int state=WAITING,generation;String text,name,error;
  PendingLoad(Uri uri,String taskId){this.uri=uri;this.taskId=taskId;}
 }
 private static final class Incoming {
  final Intent intent;final int generation;
  Incoming(Intent intent,int generation){this.intent=intent;this.generation=generation;}
 }
 private static final class PendingSave {
  final String tabId,text; final boolean exit,close;
  Uri uri;String name,error;boolean writing,done;
  PendingSave(String tabId,String text,boolean exit,boolean close){this.tabId=tabId;this.text=text;this.exit=exit;this.close=close;}
 }
 private static final class WorkspaceSession {
  final ExecutorService io=Executors.newSingleThreadExecutor(r->new Thread(r,"markdown-session-io"));
  final ArrayList<DocumentTab> tabs=new ArrayList<>();
  final ArrayDeque<Intent> incomingQueue=new ArrayDeque<>();
  final LinkedHashMap<String,PendingLoad> pendingLoads=new LinkedHashMap<>();
  final Set<String> heldTaskIds=new LinkedHashSet<>(),releasedTaskIds=new LinkedHashSet<>();
  final LinkedHashMap<String,Long> pendingTaskReleases=new LinkedHashMap<>();
  Intent activeIncoming;
  InternalDraft activeDraft;
  PendingSave pendingSave;
  int incomingGeneration;
  int editorRevision;
  String currentTabId,editorTabId,editorToken;
  long workspaceVersion,persistedVersion,completedVersion,exitVersion,editGeneration,exitEditGeneration,exitGeneration;
  boolean workspaceFailure;
  private WeakReference<MarkdownActivity> owner;

  synchronized void attach(MarkdownActivity activity){owner=new WeakReference<>(activity);}
  synchronized void detach(MarkdownActivity activity){MarkdownActivity current=owner==null?null:owner.get();if(current==activity)owner=null;}
  synchronized boolean owns(MarkdownActivity activity){return owner!=null&&owner.get()==activity;}
  synchronized DocumentTab currentTab(){
   if(currentTabId!=null)for(DocumentTab tab:tabs)if(currentTabId.equals(tab.id))return tab;
   return tabs.isEmpty()?null:tabs.get(0);
  }
  synchronized void bindEditor(String tabId,String token){editorTabId=tabId;editorToken=token;editorRevision=0;}
  synchronized DocumentTab acceptEditorChange(String tabId,String token,String text,int revision){
   if(revision<editorRevision)return null;
   DocumentTab tab=acceptEditorText(tabId,token,text);if(tab!=null)editorRevision=revision;return tab;
  }
  synchronized DocumentTab acceptEditorText(String tabId,String token,String text){
   if(tabId==null||token==null||!tabId.equals(editorTabId)||!token.equals(editorToken))return null;
   for(DocumentTab tab:tabs)if(tabId.equals(tab.id)){if(!tab.text.equals(text)){tab.text=text;tab.dirty=true;editGeneration++;}return tab;}
   return null;
  }
  synchronized DocumentTab acceptEditorSnapshot(String tabId,String token,String text,String view){
   DocumentTab tab=acceptEditorText(tabId,token,text);if(tab==null)return null;
   try{if(view!=null&&view.length()<16384)tab.view=new JSONObject(view);}catch(Exception ignored){}
   return tab;
  }
  synchronized void retainTask(String id){if(id!=null){releasedTaskIds.remove(id);heldTaskIds.add(id);}}
  synchronized boolean releaseTask(String id){
   if(id==null||!releasedTaskIds.add(id))return false;
   heldTaskIds.remove(id);pendingTaskReleases.remove(id);
   try{ModuleRuntime.releaseTaskInput(id);}catch(RuntimeException ignored){}
   return true;
  }
  synchronized void queueTaskRelease(String id){if(id!=null)pendingTaskReleases.put(id,workspaceVersion+1);}
  synchronized long beginPersist(){return ++workspaceVersion;}
  synchronized void persisted(long version){
   persistedVersion=Math.max(persistedVersion,version);completedVersion=Math.max(completedVersion,version);workspaceFailure=false;
   Iterator<Map.Entry<String,Long>> iterator=pendingTaskReleases.entrySet().iterator();
   while(iterator.hasNext()){Map.Entry<String,Long> entry=iterator.next();if(entry.getValue()<=version){String id=entry.getKey();iterator.remove();if(releasedTaskIds.add(id)){heldTaskIds.remove(id);try{ModuleRuntime.releaseTaskInput(id);}catch(RuntimeException ignored){}}}}
  }
  synchronized void persistFailed(){workspaceFailure=true;}
  synchronized void failedPersist(long version){completedVersion=Math.max(completedVersion,version);workspaceFailure=true;}
  synchronized boolean hasPendingWork(){return activeIncoming!=null||!incomingQueue.isEmpty()||!pendingLoads.isEmpty()||pendingSave!=null;}
  synchronized boolean hasPendingReleases(){return !pendingTaskReleases.isEmpty();}
  synchronized Incoming beginIncoming(){
   if(activeIncoming==null&&!incomingQueue.isEmpty())activeIncoming=incomingQueue.removeFirst();
   return activeIncoming==null?null:new Incoming(activeIncoming,++incomingGeneration);
  }
  synchronized boolean isIncomingCurrent(int generation){return generation==incomingGeneration&&activeIncoming!=null;}
  synchronized void completeIncoming(int generation){if(isIncomingCurrent(generation)){activeIncoming=null;activeDraft=null;}}
  synchronized PendingLoad addLoad(Uri uri,String taskId){PendingLoad load=new PendingLoad(uri,taskId);pendingLoads.put(load.id,load);return load;}
  synchronized PendingLoad load(String id){return pendingLoads.get(id);}
  synchronized int beginLoadSnapshot(String id){
   PendingLoad load=pendingLoads.get(id);if(load==null||load.state==PendingLoad.READING||load.state==PendingLoad.READY||load.state==PendingLoad.FAILED)return -1;
   load.state=PendingLoad.WAITING;return ++load.generation;
  }
  synchronized boolean markLoadReading(String id,int generation){
   PendingLoad load=pendingLoads.get(id);if(load==null||load.state!=PendingLoad.WAITING||load.generation!=generation)return false;
   load.state=PendingLoad.READING;return true;
  }
  synchronized void completeLoad(String id,String text,String name,String error){
   PendingLoad load=pendingLoads.get(id);if(load==null||load.state!=PendingLoad.READING)return;
   load.text=text;load.name=name;load.error=error;load.state=error==null?PendingLoad.READY:PendingLoad.FAILED;
  }
  synchronized List<PendingLoad> loads(){return new ArrayList<>(pendingLoads.values());}
  synchronized void removeLoad(String id){pendingLoads.remove(id);}
  synchronized void finishReleaseAll(){
   // A forced finish is not permission to discard an input whose draft never committed.
   // Explicit "close and discard" uses releaseTask directly for that one tab.
   for(String id:new ArrayList<>(heldTaskIds))if(!pendingTaskReleases.containsKey(id))releaseTask(id);
  }
  void notifyOwner(){MarkdownActivity activity;synchronized(this){activity=owner==null?null:owner.get();}if(activity!=null&&!activity.isDestroyed())activity.runOnUiThread(activity::onSessionUpdated);}
 }
 private static final class HeadingItem {String text,key;int level,line=-1;}

 @Override public void onCreate(Bundle state){
  super.onCreate(state);
  if(state!=null)modelRequestId=state.getString("modelRequestId");
  Object retained=getLastNonConfigurationInstance();
  WorkspaceSession restored=retained instanceof WorkspaceSession?(WorkspaceSession)retained:null;
  if(restored==null&&!requireDocumentPack()){packRejected=true;rejectPendingTask(getIntent());return;}
  workspace=new AtomicFile(new File(getFilesDir(),"markdown-workspace.json"));
  bindSession(restored==null?new WorkspaceSession():restored);
  if(restored==null){restoreWorkspace();if(current!=null)session.currentTabId=current.id;}
  current=session.currentTab();
  if(current==null){current=new DocumentTab();tabs.add(current);session.currentTabId=current.id;}
  selectState(current);
  build();
  if(restored==null){
   if(state==null){incomingQueue.add(new Intent(getIntent()));retainTask(taskId(getIntent()));}
  }else{
   if(session.hasPendingWork()||session.exitVersion!=0)setBusy(true);
   if(session.workspaceFailure||session.hasPendingReleases())persistWorkspace();
   handler.post(this::onSessionUpdated);
  }
 }
 private void bindSession(WorkspaceSession value){
  session=value;io=value.io;tabs=value.tabs;incomingQueue=value.incomingQueue;
  heldTaskIds=value.heldTaskIds;releasedTaskIds=value.releasedTaskIds;session.attach(this);
 }
 @Override public Object onRetainNonConfigurationInstance(){
  if(packRejected||session==null)return null;
  syncCurrent();session.currentTabId=current.id;session.detach(this);retainedSession=true;return session;
 }
 public static boolean isDocumentPackSupported(Context context){return context!=null&&versionAtLeast(ModuleDataStore.metadata(context,"documents").optString("version",""),MIN_DOCUMENT_PACK_VERSION);}
 /** Explicit internal factory. A nonce makes the action one-shot and rejects externally forged drafts. */
 public static Intent newDocumentIntent(Context context,String name,String initialText){
  return newDocumentIntent(context,name,initialText,null);
 }
 public static Intent newDocumentIntent(Context context,String name,String initialText,String taskId){
  if(context==null)throw new IllegalArgumentException("context");
  String checkedName=documentName(name),checkedText=initialText==null?"":initialText;
  if(checkedText.length()>TextFiles.MAX_CHARS)throw new IllegalArgumentException("初始内容超过 20 万字符");
  if(taskId!=null&&!validTaskId(taskId))throw new IllegalArgumentException("无效任务编号");
  pruneInternalDrafts();
  String nonce=UUID.randomUUID().toString();
  internalDrafts.put(nonce,new InternalDraft(checkedName,checkedText,taskId));
  Intent intent=new Intent(context,MarkdownActivity.class).setAction(ACTION_NEW_DOCUMENT).putExtra(EXTRA_NEW_DRAFT,nonce);
  if(taskId!=null)intent.putExtra(EXTRA_TASK_ID,taskId);
  if(!(context instanceof Activity))intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  return intent;
 }
 private int dp(int value){return ToolUi.dp(this,value);}
 private TextView action(String text,String description,Runnable run){
  TextView view=ToolUi.text(this,text,14);view.setGravity(Gravity.CENTER);view.setMinHeight(dp(48));
  view.setPadding(dp(10),0,dp(10),0);view.setSingleLine(true);view.setContentDescription(description);
  ToolUi.styleHeaderAction(this,view);view.setOnClickListener(v->run.run());view.setFocusable(false);buttonRole(view);return view;
 }
 private void buttonRole(View view){view.setAccessibilityDelegate(new View.AccessibilityDelegate(){@Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName(Button.class.getName());info.setSelected(host.isSelected());}});}
 private ImageButton icon(String key,String description,Runnable run){ImageButton button=AppIcons.button(this,key,description,run);ToolUi.styleIconButton(this,button,ToolUi.ICON_DEFAULT);button.setFocusable(false);button.setOnTouchListener((v,event)->{if(event.getActionMasked()==MotionEvent.ACTION_DOWN)js("window.jian.rememberSelection&&window.jian.rememberSelection()");return false;});return button;}
 private RippleDrawable actionSurface(boolean primary,int radius,int ink,int fill){
  StateListDrawable surface=new StateListDrawable();
  surface.addState(new int[]{-android.R.attr.state_enabled},ToolUi.shape(this,primary?ToolUi.DISABLED_BG:Color.TRANSPARENT,radius,0));
  if(!primary)surface.addState(new int[]{android.R.attr.state_focused},ToolUi.shape(this,Color.TRANSPARENT,radius,ink));
  surface.addState(new int[]{primary?android.R.attr.state_activated:android.R.attr.state_selected},ToolUi.shape(this,primary?ink:fill,radius,0));
  surface.addState(new int[]{},ToolUi.shape(this,primary?fill:Color.TRANSPARENT,radius,0));
  return new RippleDrawable(ColorStateList.valueOf(0x18000000),surface,ToolUi.shape(this,Color.WHITE,radius,0));
 }
 private ImageButton saveAction(){
  ImageButton button=AppIcons.button(this,"save","保存文档",this::save);
  button.setFocusable(false);
  button.setBackground(actionSurface(true,16,EDIT_INK,EDIT_FILL));
  button.setImageTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{android.R.attr.state_activated},new int[]{}},new int[]{ToolUi.DISABLED_TEXT,ToolUi.ON_BRAND_STRONG,EDIT_INK}));
  return button;
 }
 private void line(LinearLayout parent){View v=new View(this);v.setBackgroundColor(ToolUi.LINE);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));}
 private void build(){
  ToolUi.window(this);getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
  LinearLayout page=new LinearLayout(this);page.setOrientation(1);page.setBackgroundColor(ToolUi.BG);
  if(Build.VERSION.SDK_INT>=35)page.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());int bottom=Math.max(b.bottom,i.getInsets(WindowInsets.Type.ime()).bottom);v.setPadding(b.left,b.top,b.right,bottom);return i;});
  LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(4),0,dp(4),0);top.setBackgroundColor(ToolUi.SURFACE);top.setTag("jian-toolbar");
  top.addView(icon("back","返回",this::onBackPressed),new LinearLayout.LayoutParams(dp(48),dp(56)));
  title=ToolUi.text(this,"",18);title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);title.setTypeface(null,Typeface.BOLD);
  top.addView(title,new LinearLayout.LayoutParams(0,dp(56),1));title.setGravity(Gravity.CENTER_VERTICAL);
  save=saveAction();LinearLayout.LayoutParams saveSize=new LinearLayout.LayoutParams(dp(48),dp(48));saveSize.setMarginStart(dp(4));saveSize.setMarginEnd(dp(4));top.addView(save,saveSize);
  outlineAction=icon("outline","展开文档目录",this::toggleOutline);outlineAction.setBackground(actionSurface(false,16,DOCUMENT_INK,DOCUMENT_FILL));outlineAction.setImageTintList(ToolUi.stateColors(ToolUi.ICON_DEFAULT,DOCUMENT_INK));top.addView(outlineAction,new LinearLayout.LayoutParams(dp(48),dp(48)));
  moreAction=icon("more","更多文档操作",this::menu);top.addView(moreAction,new LinearLayout.LayoutParams(dp(48),dp(56)));page.addView(top);line(page);

  LinearLayout tabBar=new LinearLayout(this);tabBar.setGravity(Gravity.CENTER_VERTICAL);tabBar.setBackgroundColor(ToolUi.SURFACE_GROUP);
  tabScroll=new HorizontalScrollView(this);tabScroll.setHorizontalScrollBarEnabled(false);tabStrip=new LinearLayout(this);tabScroll.addView(tabStrip);
  tabBar.addView(tabScroll,new LinearLayout.LayoutParams(0,dp(48),1));tabBar.addView(icon("add","新建临时草稿",this::newTab),new LinearLayout.LayoutParams(dp(48),dp(48)));page.addView(tabBar);line(page);
  searchBar=new LinearLayout(this);searchBar.setGravity(Gravity.CENTER_VERTICAL);searchBar.setBackgroundColor(ToolUi.SURFACE_GROUP);searchBar.setPadding(dp(8),0,0,0);
  searchInput=new EditText(this);searchInput.setSingleLine(true);searchInput.setTextSize(14);searchInput.setHint("查找文字");ToolUi.styleInput(this,searchInput);searchInput.setPadding(dp(12),0,dp(8),0);searchBar.addView(searchInput,new LinearLayout.LayoutParams(0,dp(48),1));
  searchCount=ToolUi.text(this,"0/0",12);searchCount.setGravity(Gravity.CENTER);searchCount.setTextColor(ToolUi.MUTED);searchCount.setMinWidth(dp(48));searchCount.setMaxWidth(dp(88));searchCount.setSingleLine(true);searchCount.setEllipsize(android.text.TextUtils.TruncateAt.END);searchCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);searchBar.addView(searchCount,new LinearLayout.LayoutParams(-2,dp(48)));
  searchBar.addView(icon("previous","上一处",()->search("previous")),new LinearLayout.LayoutParams(dp(48),dp(48)));searchBar.addView(icon("next","下一处",()->search("next")),new LinearLayout.LayoutParams(dp(48),dp(48)));searchBar.addView(icon("close","关闭查找",this::closeSearch),new LinearLayout.LayoutParams(dp(48),dp(48)));searchBar.setVisibility(View.GONE);page.addView(searchBar);
  searchInput.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){if(ready)search("new");}public void afterTextChanged(Editable e){}});

  body=new FrameLayout(this);body.setBackgroundColor(ToolUi.SURFACE);page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
  editor=new WebView(this);editor.setBackgroundColor(ToolUi.SURFACE);WebSettings settings=editor.getSettings();settings.setJavaScriptEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setDomStorageEnabled(false);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setSupportZoom(false);settings.setDefaultTextEncodingName("UTF-8");CookieManager.getInstance().setAcceptThirdPartyCookies(editor,false);
  editor.addJavascriptInterface(new Bridge(),"Jian");
  editor.setWebViewClient(new WebViewClient(){
   @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
   @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){Uri u=r.getUrl();String path=u.getPath();if("https".equals(u.getScheme())&&"appassets.androidplatform.net".equals(u.getHost())&&u.getPort()==-1&&path!=null&&path.startsWith("/editor/")&&!path.contains("..")){try{String name=path.substring(1);String type=name.endsWith(".html")?"text/html":name.endsWith(".js")?"application/javascript":name.endsWith(".css")?"text/css":name.endsWith(".woff2")?"font/woff2":name.endsWith(".woff")?"font/woff":name.endsWith(".ttf")?"font/ttf":"application/octet-stream";return new WebResourceResponse(type,type.startsWith("font/")?null:"UTF-8",ModuleDataStore.asset(MarkdownActivity.this,"documents",name));}catch(Exception ignored){}}return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));}
  });editor.setWebChromeClient(new WebChromeClient(){@Override public boolean onConsoleMessage(ConsoleMessage message){if(message.messageLevel()==ConsoleMessage.MessageLevel.ERROR){ConsoleDiagnostic safe=describeConsole(message.message(),message.sourceId(),message.lineNumber());runOnUiThread(()->recordConsole(safe));}return true;}});body.addView(editor,new FrameLayout.LayoutParams(-1,-1));
  scrim=new View(this);scrim.setBackgroundColor(ToolUi.SCRIM);scrim.setOnClickListener(v->setOutlineOpen(false));body.addView(scrim,new FrameLayout.LayoutParams(-1,-1));
  outlinePanel=new LinearLayout(this);outlinePanel.setOrientation(1);outlinePanel.setBackgroundColor(ToolUi.SURFACE);
  LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);heading.setPadding(dp(16),0,0,0);
  TextView caption=ToolUi.text(this,"目录",16);caption.setTypeface(null,Typeface.BOLD);caption.setTextColor(DOCUMENT_INK);heading.setBackgroundColor(DOCUMENT_FILL);heading.addView(caption,new LinearLayout.LayoutParams(0,dp(48),1));heading.addView(icon("close","关闭目录",()->setOutlineOpen(false)),new LinearLayout.LayoutParams(dp(48),dp(48)));outlinePanel.addView(heading);line(outlinePanel);
  ScrollView outlineScroll=new ScrollView(this);outlineRows=new LinearLayout(this);outlineRows.setOrientation(1);outlineRows.setPadding(dp(8),dp(8),dp(8),dp(16));outlineScroll.addView(outlineRows);outlinePanel.addView(outlineScroll,new LinearLayout.LayoutParams(-1,0,1));body.addView(outlinePanel,new FrameLayout.LayoutParams(dp(280),-1,Gravity.LEFT));
  body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol)layoutOutline();});line(page);
  toolPanelContainer=new ScrollView(this){
   @Override protected void onMeasure(int widthSpec,int heightSpec){
    int available=MeasureSpec.getMode(heightSpec)==MeasureSpec.UNSPECIFIED?dp(getResources().getConfiguration().screenHeightDp):MeasureSpec.getSize(heightSpec);
    int limit=Math.min(available,Math.max(dp(48),Math.round(available*0.4f)));
    super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
   }
  };
  toolPanelContainer.setBackgroundColor(EDIT_FILL);toolPanelContainer.setVisibility(View.GONE);
  toolPanel=new LinearLayout(this);toolPanel.setOrientation(LinearLayout.VERTICAL);toolPanel.setPadding(dp(12),dp(4),dp(12),dp(4));toolPanelContainer.addView(toolPanel);page.addView(toolPanelContainer,new LinearLayout.LayoutParams(-1,-2));
  HorizontalScrollView ribbonScroll=new HorizontalScrollView(this);ribbonScroll.setFillViewport(true);ribbonScroll.setHorizontalScrollBarEnabled(false);ribbonScroll.setBackgroundColor(ToolUi.SURFACE);formatTools=new LinearLayout(this);formatTools.setGravity(Gravity.CENTER_VERTICAL);formatTools.setPadding(dp(4),0,dp(4),0);ribbonScroll.addView(formatTools);page.addView(ribbonScroll,new LinearLayout.LayoutParams(-1,dp(56)));
  status=ToolUi.text(this,"",12);status.setPadding(dp(16),0,dp(16),0);status.setCompoundDrawablePadding(dp(8));status.setGravity(Gravity.CENTER_VERTICAL);status.setMaxLines(1);status.setEllipsize(android.text.TextUtils.TruncateAt.END);status.setOnClickListener(v->showStatusDetails());page.addView(status,new LinearLayout.LayoutParams(-1,dp(28)));
  showStatus("正在打开…",StatusTone.WORKING);
  setContentView(page);renderTabs();renderRibbon();layoutOutline();refresh();editor.loadUrl(ORIGIN+"editor/index.html");handler.postDelayed(()->{if(!ready&&!isDestroyed())showStatus("编辑器启动失败。请确认文档数据包 v0.4.0 已导入，并更新 Android System WebView 后重试。",StatusTone.ERROR);},18000);
 }
 static final class ConsoleDiagnostic {
  final String category,summary,details;
  ConsoleDiagnostic(String category,String summary,String details){this.category=category;this.summary=summary;this.details=details;}
 }
 /** Never copy the raw console message/source into UI or logs: they may contain document data. */
 static ConsoleDiagnostic describeConsole(String message,String source,int line){
  String raw=message==null?"":message,lower=raw.toLowerCase(Locale.ROOT);
  boolean policy=(lower.contains("content security policy")||lower.contains("securitypolicy"))
          &&(lower.contains("refused")||lower.contains("violat"));
  String category,summary;
  if(policy){category="RESOURCE_POLICY";summary="资源已被安全策略阻止 · 查看详情";}
  else{category="SCRIPT_ERROR";summary="编辑器发生脚本异常 · 查看详情";}
  String kind=policy?(lower.contains("font-src")||lower.contains("load the font")?"字体加载已阻止":lower.contains("img-src")||lower.contains("image")?"图片加载已阻止":lower.contains("connect-src")?"网络连接已阻止":lower.contains("script-src")?"脚本资源已阻止":"资源加载已阻止"):
          lower.contains("syntaxerror")?"SyntaxError":lower.contains("typeerror")?"TypeError":lower.contains("referenceerror")?"ReferenceError":lower.contains("rangeerror")?"RangeError":"控制台 Error";
  String resource="来源已隐藏";
  if(source!=null&&source.startsWith(ORIGIN+"editor/")){
   String path=source.substring((ORIGIN+"editor/").length()).split("[?#]",2)[0];
   if(path.matches("(?:assets/)?[A-Za-z0-9_.-]{1,120}\\.(?:js|css|html)"))resource="内置编辑器 / "+path;
  }
  String fingerprint;
  try{java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");byte[] hash=digest.digest((category+"\n"+raw+"\n"+source+"\n"+line).getBytes(StandardCharsets.UTF_8));StringBuilder value=new StringBuilder();for(int i=0;i<6;i++)value.append(String.format(Locale.ROOT,"%02x",hash[i]&255));fingerprint=value.toString();}
  catch(java.security.NoSuchAlgorithmException unavailable){fingerprint="unavailable";}
  String details="类型："+kind+"\n来源："+resource+"\n行号："+Math.max(1,line)+"\n诊断编号："+fingerprint
          +(policy?"\n受限资源未加载；可继续编辑，并检查字体或格式是否受影响。":"\n请记录诊断编号、行号和操作步骤；可尝试切换原文模式并保存文档。")
          +"\n资源地址、内嵌图像数据和原始控制台内容未展示。";
  return new ConsoleDiagnostic(category,summary,details);
 }
 private void recordConsole(ConsoleDiagnostic safe){
  if(isDestroyed()||session==null||!session.owns(this))return;
  consoleDiagnostic=safe;consoleErrorCount++;
  if(statusError==null)showStatus(safe.summary,StatusTone.DIAGNOSTIC);
 }
 private void showConsoleDetails(){if(consoleDiagnostic!=null)new AlertDialog.Builder(this).setTitle(consoleDiagnostic.category.equals("RESOURCE_POLICY")?"资源安全提示":"编辑器异常").setMessage(consoleDiagnostic.details+"\n本页累计错误记录："+consoleErrorCount).setPositiveButton("知道了",null).show();}
 private void js(String code){if(!isDestroyed()&&editor!=null)editor.evaluateJavascript(code,null);}
 private void boot(){if(!webLoaded)return;ready=false;revision=0;refresh();js("window.jian&&window.jian.boot("+JSONObject.quote(markdown)+","+JSONObject.quote(token)+","+current.view.toString()+","+JSONObject.quote(current.id)+")");}
 private final class Bridge {
  @JavascriptInterface public void ready(){runOnUiThread(()->{if(session.owns(MarkdownActivity.this)&&!isDestroyed()){webLoaded=true;boot();}});}
  @JavascriptInterface public void loaded(String t){runOnUiThread(()->{if(session.owns(MarkdownActivity.this)&&!isDestroyed()&&token.equals(t)){ready=true;if(busy)js("window.jian.lock&&window.jian.lock(true)");refresh();setStatus();if(outlineOpen)requestOutline();onSessionUpdated();drainIncoming();}});}
  @JavascriptInterface public void failed(String message){runOnUiThread(()->{if(session.owns(MarkdownActivity.this)&&!isDestroyed())showStatus(message,StatusTone.ERROR);});}
  @JavascriptInterface public String clipboard(String t){
  if(!session.owns(MarkdownActivity.this)||isDestroyed())return "";
  ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(clipboard==null||!clipboard.hasPrimaryClip())return "";
  android.content.ClipData data=clipboard.getPrimaryClip();if(data==null||data.getItemCount()==0)return "";
  CharSequence value=data.getItemAt(0).coerceToText(MarkdownActivity.this);if(value==null||value.length()>TextFiles.MAX_CHARS)return "";return value.toString();
 }
  @JavascriptInterface public void copy(String t,String text){runOnUiThread(()->{if(!session.owns(MarkdownActivity.this)||isDestroyed()||text==null||text.isEmpty()||text.length()>TextFiles.MAX_CHARS)return;ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(clipboard!=null){clipboard.setPrimaryClip(ClipData.newPlainText("Markdown 选区",text));if(android.os.Build.VERSION.SDK_INT<33)Toast.makeText(MarkdownActivity.this,"已复制选中文字",Toast.LENGTH_SHORT).show();}});}
  @JavascriptInterface public void info(String message){runOnUiThread(()->{if(session.owns(MarkdownActivity.this)&&!isDestroyed())Toast.makeText(MarkdownActivity.this,message,Toast.LENGTH_SHORT).show();});}
  @JavascriptInterface public void changed(String t,String text,int value){runOnUiThread(()->{if(text.length()>TextFiles.MAX_CHARS||session.acceptEditorChange(current.id,t,text,value)==null)return;if(!session.owns(MarkdownActivity.this)||isDestroyed())return;revision=value;if(!markdown.equals(text)){markdown=text;dirty=true;syncCurrent();refresh();setStatus();handler.removeCallbacks(persist);handler.postDelayed(persist,600);if(sourceMode&&outlineOpen){handler.removeCallbacks(refreshSourceOutline);handler.postDelayed(refreshSourceOutline,500);}}});}
  @JavascriptInterface public void snapshot(String t,int id,String text){runOnUiThread(()->{if(text.length()>TextFiles.MAX_CHARS){if(session.owns(MarkdownActivity.this)&&!isDestroyed()){abortSave();ToolUi.error(MarkdownActivity.this,"文档超过 20 万字符，请先缩短内容。");}return;}if(session.acceptEditorText(current.id,t,text)==null)return;if(!session.owns(MarkdownActivity.this)||isDestroyed())return;Consumer<String> callback=snapshots.remove(id);if(callback==null)return;if(!markdown.equals(text)){markdown=text;dirty=true;syncCurrent();refresh();}persistWorkspace();callback.accept(text);});}
  @JavascriptInterface public void capture(String t,int id,String text,String view){runOnUiThread(()->{if(session.acceptEditorSnapshot(current.id,t,text,view)==null||!session.owns(MarkdownActivity.this)||isDestroyed())return;snapshot(t,id,text);});}
  @JavascriptInterface public void formatState(String t,String json){runOnUiThread(()->{if(isDestroyed()||!token.equals(t))return;try{JSONObject state=new JSONObject(json);boolean mode=state.optBoolean("source");boolean modeChanged=mode!=sourceMode;sourceMode=mode;formatBold=state.optBoolean("bold");formatItalic=state.optBoolean("italic");formatList=state.optBoolean("list");headingLevel=state.optInt("heading");canUndo=state.optBoolean("undo");canRedo=state.optBoolean("redo");if(modeChanged){renderRibbon();setStatus();if(outlineOpen)requestOutline();}updateFormatState();}catch(Exception ignored){}});}
  @JavascriptInterface public void searchState(String t,int index,int total){runOnUiThread(()->{if(!isDestroyed()&&token.equals(t)&&searchCount!=null)searchCount.setText(total==0?"无结果":index+"/"+total);});}
  @JavascriptInterface public void outline(String t,String json){runOnUiThread(()->{if(isDestroyed()||!token.equals(t)||sourceMode)return;try{JSONArray array=new JSONArray(json);headings.clear();for(int i=0;i<array.length()&&i<2000;i++){JSONObject obj=array.getJSONObject(i);HeadingItem h=new HeadingItem();h.text=obj.optString("content");h.level=Math.max(1,Math.min(6,obj.optInt("lvl",1)));h.key=obj.getString("slug");headings.add(h);}renderOutline();}catch(Exception ignored){}});}
 }
 private void snapshot(Consumer<String> next){
  if(!ready){next.accept(markdown);return;}int id=++requestId;String requestedToken=token;snapshots.put(id,next);js("window.jian.snapshot("+id+")");
  handler.postDelayed(()->{if(snapshots.remove(id)!=null&&!isDestroyed()&&token.equals(requestedToken)){abortSave();ToolUi.error(this,"编辑器暂未响应，草稿已保留，请稍后重试。");}},6000);
 }
 private void syncCurrent(){if(current!=null){current.text=markdown;current.name=filename;current.uri=document;current.dirty=dirty;session.currentTabId=current.id;}}
 private void selectState(DocumentTab tab){current=tab;markdown=tab.text;filename=tab.name;document=tab.uri;dirty=tab.dirty;sourceMode=tab.view.optBoolean("sourceMode",false);formatBold=false;formatItalic=false;formatList=false;headingLevel=0;canUndo=false;canRedo=false;token=UUID.randomUUID().toString();session.currentTabId=tab.id;session.bindEditor(tab.id,token);revision=0;snapshots.clear();headings.clear();collapsed.clear();selectedHeading="";if(searchBar!=null)searchBar.setVisibility(View.GONE);panelKind="";if(toolPanelContainer!=null)toolPanelContainer.setVisibility(View.GONE);}
 private void activate(DocumentTab tab){syncCurrent();selectState(tab);renderTabs();renderRibbon();renderOutline();refresh();persistWorkspace();boot();}
 private void switchTab(DocumentTab tab){if(busy||tab==current)return;snapshot(s->activate(tab));}
 private void switchIncomingTab(DocumentTab tab,Runnable after){if(tab==current){after.run();return;}snapshot(s->{activate(tab);after.run();});}
 private DocumentTab newDocument(String text,Uri uri,String name,boolean changed,String taskId){DocumentTab tab=new DocumentTab();boolean taskInput=validTaskId(taskId);tab.text=text;tab.uri=taskInput?null:uri;tab.name=name;tab.dirty=changed||taskInput;tabs.add(tab);holdTask(tab,taskId);if(taskInput)session.queueTaskRelease(taskId);activate(tab);return tab;}
 private boolean capacity(){if(tabs.size()<MAX_TABS)return true;ToolUi.error(this,"最多同时打开 20 份文档，请先关闭不需要的标签。");return false;}
 private String nextDraftName(){for(int n=1;;n++){String name="草稿 "+n+".md";boolean used=false;for(DocumentTab tab:tabs)if(name.equals(tab.name)){used=true;break;}if(!used)return name;}}
 private void newTab(){if(!busy&&capacity())snapshot(s->newDocument("",null,nextDraftName(),false,null));}
 private void renderTabs(){
  if(tabStrip==null)return;StringBuilder signature=new StringBuilder(current==null?"":current.id);for(DocumentTab tab:tabs)signature.append('|').append(tab.id).append(tab.name).append(tab.dirty);if(signature.toString().equals(tabSignature))return;tabSignature=signature.toString();tabStrip.removeAllViews();
  for(DocumentTab tab:tabs){LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);if(tab==current)row.setBackground(ToolUi.shape(this,DOCUMENT_FILL,12,0));
   TextView label=action(tab.name,"切换文档："+tab.name+(tab.dirty?"，未保存":""),()->switchTab(tab));label.setTextSize(13);label.setMinWidth(dp(48));label.setMaxWidth(dp(148));label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);label.setTextColor(tab==current?DOCUMENT_INK:ToolUi.MUTED);label.setSelected(tab==current);if(tab==current)label.setTypeface(null,Typeface.BOLD);
   if(tab.dirty){Drawable mark=AppIcons.drawable(this,"edit",ToolUi.WARNING);mark.setBounds(0,0,dp(14),dp(14));label.setCompoundDrawablesRelative(mark,null,null,null);label.setCompoundDrawablePadding(dp(4));}row.addView(label,new LinearLayout.LayoutParams(-2,dp(48)));
   row.addView(icon("close","关闭文档："+tab.name,()->closeTab(tab)),new LinearLayout.LayoutParams(dp(48),dp(48)));tabStrip.addView(row);
  }
  tabScroll.post(()->{int index=tabs.indexOf(current);if(index>=0&&index<tabStrip.getChildCount()){View v=tabStrip.getChildAt(index);tabScroll.smoothScrollTo(Math.max(0,v.getLeft()-dp(20)),0);}});
 }
 private void closeTab(DocumentTab tab){if(busy)return;snapshot(s->{if(tab!=current)activate(tab);if(dirty)exitDialog(true);else removeCurrentTab();});}
 private void removeCurrentTab(){int index=tabs.indexOf(current);String releasedTask=current.taskId;js("window.jian.forgetSession&&window.jian.forgetSession("+JSONObject.quote(current.id)+")");tabs.remove(current);if(tabs.isEmpty())tabs.add(new DocumentTab());selectState(tabs.get(Math.min(Math.max(0,index),tabs.size()-1)));releaseTask(releasedTask);renderTabs();renderRibbon();renderOutline();refresh();persistWorkspace();boot();}
 private void renderRibbon(){
  if(formatTools==null)return;formatTools.removeAllViews();formatButtons.clear();
  quick("undo","撤销",()->command("undo",""));quick("redo","重做",()->command("redo",""));
  if(!sourceMode){quick("heading","标题",()->showToolPanel("style"));quick("bold","加粗",()->command("format","strong"));quick("italic","斜体",()->command("format","em"));quick("list","列表",()->command("paragraph","ul-bullet"));quick("add","插入",()->showToolPanel("insert"));}
  else{quick("preview","排版",this::toggleSource);quick("copy","复制",this::copyAll);quick("search","查找",this::find);}
  updateFormatState();
 }
 private void quick(String key,String label,Runnable run){
  LinearLayout button=new LinearLayout(this);button.setOrientation(1);button.setGravity(Gravity.CENTER);button.setFocusable(false);button.setMinimumWidth(dp(48));button.setMinimumHeight(dp(48));button.setBackground(actionSurface(false,16,EDIT_INK,EDIT_FILL));
  ImageView image=AppIcons.image(this,key,ToolUi.ICON_DEFAULT,24);image.setDuplicateParentStateEnabled(true);image.setImageTintList(ToolUi.stateColors(ToolUi.ICON_DEFAULT,EDIT_INK));button.addView(image,new LinearLayout.LayoutParams(dp(24),dp(24)));
  TextView name=ToolUi.text(this,label,12);name.setDuplicateParentStateEnabled(true);name.setTextColor(ToolUi.stateColors(ToolUi.MUTED,EDIT_INK));name.setIncludeFontPadding(false);name.setGravity(Gravity.CENTER);name.setSingleLine(true);button.addView(name,new LinearLayout.LayoutParams(-1,-2));
  button.setContentDescription(label);button.setTooltipText(label);buttonRole(button);button.setOnTouchListener((v,e)->{if(e.getActionMasked()==MotionEvent.ACTION_DOWN)js("window.jian.rememberSelection&&window.jian.rememberSelection()");return false;});button.setOnClickListener(v->{if(!busy&&ready)run.run();});formatTools.addView(button,new LinearLayout.LayoutParams(dp(48),dp(56),1));formatButtons.put(key,button);
 }
 private void updateFormatState(){
  for(Map.Entry<String,View> entry:formatButtons.entrySet()){
   String key=entry.getKey();View view=entry.getValue();
   boolean enabled=!busy&&ready&&(!key.equals("undo")||canUndo)&&(!key.equals("redo")||canRedo);
   boolean selected=key.equals("bold")&&formatBold||key.equals("italic")&&formatItalic||key.equals("heading")&&(headingLevel>0||"style".equals(panelKind))||key.equals("list")&&formatList||key.equals("add")&&"insert".equals(panelKind);
   view.setEnabled(enabled);view.setSelected(selected);
  }
 }
 private void showToolPanel(String kind){if(busy||!ready)return;js("window.jian.rememberSelection&&window.jian.rememberSelection()");if(kind.equals(panelKind)){closeToolPanel();return;}hideKeyboard();panelKind=kind;toolPanel.removeAllViews();LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);TextView caption=ToolUi.text(this,kind.equals("style")?"段落":"插入",16);caption.setTypeface(null,Typeface.BOLD);caption.setTextColor(EDIT_INK);header.addView(caption,new LinearLayout.LayoutParams(0,dp(48),1));header.addView(icon("close","收起工具面板",this::closeToolPanel),new LinearLayout.LayoutParams(dp(48),dp(48)));toolPanel.addView(header);
  if(kind.equals("style")){panelRow(new String[]{"heading","heading","heading"},new String[]{"正文","标题 1","标题 2"},new Runnable[]{()->paragraph("paragraph"),()->paragraph("heading 1"),()->paragraph("heading 2")});panelRow(new String[]{"heading","heading","more"},new String[]{"标题 3","标题 4","更多级别"},new Runnable[]{()->paragraph("heading 3"),()->paragraph("heading 4"),this::chooseHeading});}
  else {panelRow(new String[]{"ordered_list","task","quote"},new String[]{"有序列表","任务清单","引用"},new Runnable[]{()->paragraph("ol-order"),()->paragraph("ul-task"),()->paragraph("blockquote")});panelRow(new String[]{"code","table"},new String[]{"代码块","表格"},new Runnable[]{()->paragraph("pre"),()->{command("table","");closeToolPanel();}});}
  toolPanelContainer.setVisibility(View.VISIBLE);toolPanelContainer.scrollTo(0,0);updateFormatState();
 }
 private void paragraph(String kind){command("paragraph",kind);closeToolPanel();}
 private void panelRow(String[] keys,String[] labels,Runnable[] actions){
  LinearLayout row=new LinearLayout(this);
  for(int i=0;i<keys.length;i++){
   Runnable run=actions[i];LinearLayout button=new LinearLayout(this);button.setOrientation(LinearLayout.VERTICAL);button.setGravity(Gravity.CENTER);button.setMinimumHeight(dp(56));button.setPadding(dp(4),dp(4),dp(4),dp(4));
   button.addView(AppIcons.image(this,keys[i],EDIT_INK,20),new LinearLayout.LayoutParams(dp(20),dp(20)));
   TextView label=ToolUi.text(this,labels[i],13);label.setGravity(Gravity.CENTER);label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);button.addView(label,new LinearLayout.LayoutParams(-1,-2));
   button.setContentDescription(labels[i]);button.setFocusable(true);buttonRole(button);button.setOnClickListener(v->run.run());button.setBackground(actionSurface(false,12,EDIT_INK,EDIT_FILL));
   LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(4),dp(2),dp(4),dp(2));row.addView(button,p);
  }
  toolPanel.addView(row);
 }
 private void closeToolPanel(){panelKind="";if(toolPanelContainer!=null)toolPanelContainer.setVisibility(View.GONE);updateFormatState();}
 private void command(String kind,String arg){if(ready&&!busy)js("window.jian.command("+JSONObject.quote(kind)+","+JSONObject.quote(arg)+")");}
 private void chooseHeading(){js("window.jian.rememberSelection&&window.jian.rememberSelection()");new AlertDialog.Builder(this).setTitle("段落样式").setSingleChoiceItems(new String[]{"正文","标题 1","标题 2","标题 3","标题 4","标题 5","标题 6"},headingLevel,(d,n)->{command("paragraph",n==0?"paragraph":"heading "+n);closeToolPanel();d.dismiss();}).setNegativeButton("取消",null).show();}
 private void toggleSource(){if(!ready||busy)return;sourceMode=!sourceMode;command("source","");renderRibbon();setStatus();if(outlineOpen)requestOutline();}
 private void copyAll(){snapshot(s->{ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(clipboard!=null){clipboard.setPrimaryClip(ClipData.newPlainText("Markdown",s));Toast.makeText(this,"已复制全文",Toast.LENGTH_SHORT).show();}});}
 private void copySelection(){js("window.jian.copySelection&&window.jian.copySelection()");}
 private void pasteSelection(){if(!ready||busy)return;ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);if(clipboard==null||!clipboard.hasPrimaryClip()){Toast.makeText(this,"剪贴板为空",Toast.LENGTH_SHORT).show();return;}js("window.jian.pasteSelection&&window.jian.pasteSelection()");}
 private void menu(){
  if(busy)return;
  js("window.jian.rememberSelection&&window.jian.rememberSelection()");
  PopupMenu popup=new PopupMenu(this,moreAction,Gravity.END);
  menuAction(popup,"打开文档",this::pick);menuAction(popup,"另存为",()->beginSave(true,false,false));
  if(!sourceMode){menuAction(popup,"复制所选文字",this::copySelection);menuAction(popup,"粘贴文字",this::pasteSelection);menuAction(popup,"查找文字",this::find);menuAction(popup,"复制全文",this::copyAll);menuAction(popup,"编辑 Markdown 原文",this::toggleSource);}
  if(EcosystemModelClient.isAvailable(this))menuAction(popup,"将选中文字发送给 SugarDot",this::sendSelectedTextToDot);
  menuAction(popup,"导出 PDF",this::print);menuAction(popup,"使用帮助",()->HelpActivity.open(this));
  popup.show();
 }
 private void menuAction(PopupMenu popup,String label,Runnable action){popup.getMenu().add(label).setOnMenuItemClickListener(item->{if(!busy)action.run();return true;});}
 private void sendSelectedTextToDot(){
  if(!ready||!foreground||selectingForModel||modelRequestId!=null)return;
  if(!MultiAppLinks.enabled(this)){modelNotice("请先在设置中开启多应用联通。");return;}
  final String editorToken=token;
  selectingForModel=true;
  // Read the current range only; never fall back to a saved range or the whole draft.
  editor.evaluateJavascript("(()=>{const src=document.getElementById('source');let t='';"
    +"if(src&&!src.hidden){t=src.value.slice(src.selectionStart,src.selectionEnd);}else{"
    +"const host=document.getElementById('editor'),s=document.getSelection();"
    +"if(host&&s&&s.rangeCount&&!s.isCollapsed&&host.contains(s.anchorNode)&&host.contains(s.focusNode))t=s.toString();}"
    +"return t.length>8192?false:t;})()", raw->{
   selectingForModel=false;
   if(!foreground||isFinishing()||isDestroyed()||!editorToken.equals(token)||modelRequestId!=null)return;
   Object value;
   try{value=new JSONTokener(raw==null?"null":raw).nextValue();}catch(JSONException error){value=null;}
   if(Boolean.FALSE.equals(value)){modelNotice("选中文字过长，请缩短后再试。");return;}
   if(!(value instanceof String)||((String)value).codePoints().allMatch(Character::isWhitespace)){modelNotice("请先在文档中选中文字。");return;}
   String text=(String)value;
   if(!EcosystemModelClient.validInput(text)){modelNotice("选中文字超过 8 KiB，请缩短后再试。");return;}
   UUID id=UUID.randomUUID();modelRequestId=id.toString();
   try{if(!MultiAppLinks.enabled(this)){modelRequestId=null;modelNotice("多应用联通已关闭。");return;}EcosystemModelClient.launch(this,MODEL_RESULT,id,text);}
   catch(RuntimeException failure){modelRequestId=null;modelNotice("SugarDot 暂不可用，请确认已安装同签名的版本。");}
  });
 }
 private void receiveModelResult(int result,Intent data){
  String expected=modelRequestId;modelRequestId=null;if(expected==null||isFinishing()||isDestroyed())return;
  EcosystemModelClient.Reply reply=EcosystemModelClient.decode(result,data,expected);
  if(reply==null){modelNotice("未能确认 SugarDot 的回复。");return;}
  if("DENIED".equals(reply.status))return;
  if(reply.text==null){
   switch(reply.status){
    case "BUSY":modelNotice("SugarDot 正在处理其他请求。");break;
    case "TIMEOUT":modelNotice("SugarDot 模型响应超时。");break;
    case "MODEL_UNAVAILABLE":modelNotice("默认文字模型暂不可用，请检查 SugarDot 的模型设置。");break;
    case "PERMISSION":modelNotice("SugarDot 未允许此次调用。");break;
    default:modelNotice("SugarDot 未能完成此次请求。");break;
   }
   return;
  }
  new AlertDialog.Builder(this).setTitle("SugarDot 回复").setMessage(reply.text).setNegativeButton("关闭",null)
   .setPositiveButton("复制",(dialog,which)->{
    ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
    if(clipboard!=null){clipboard.setPrimaryClip(ClipData.newPlainText("SugarDot 回复",reply.text));modelNotice("已复制。");}
   }).show();
 }
 private void modelNotice(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
 private void find(){if(!ready||busy)return;closeToolPanel();searchBar.setVisibility(View.VISIBLE);searchInput.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(searchInput,InputMethodManager.SHOW_IMPLICIT);search("new");}
 private void search(String direction){if(ready)js("window.jian.search("+JSONObject.quote(searchInput.getText().toString())+","+JSONObject.quote(direction)+")");}
 private void closeSearch(){searchBar.setVisibility(View.GONE);if(ready)js("window.jian.search('','new')");hideKeyboard();}
 private void print(){if(ready&&!sourceMode)((PrintManager)getSystemService(PRINT_SERVICE)).print(filename,editor.createPrintDocumentAdapter(filename),new PrintAttributes.Builder().build());else ToolUi.error(this,"请先切回排版模式，再导出 PDF。");}

 private void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(editor.getWindowToken(),0);editor.clearFocus();}
 private void toggleOutline(){if(!busy)setOutlineOpen(!outlineOpen);}
 private void setOutlineOpen(boolean open){outlineOpen=open;if(open){closeToolPanel();hideKeyboard();requestOutline();}layoutOutline();}
 private void layoutOutline(){if(body==null)return;int width=body.getWidth();wide=width>=dp(600);int paneWidth=wide?dp(236):Math.min(dp(300),Math.max(dp(180),width-dp(48)));FrameLayout.LayoutParams panel=new FrameLayout.LayoutParams(paneWidth,-1,Gravity.LEFT);outlinePanel.setLayoutParams(panel);outlinePanel.setVisibility(outlineOpen?View.VISIBLE:View.GONE);scrim.setVisibility(outlineOpen&&!wide?View.VISIBLE:View.GONE);FrameLayout.LayoutParams area=new FrameLayout.LayoutParams(-1,-1);area.leftMargin=outlineOpen&&wide?paneWidth:0;editor.setLayoutParams(area);outlineAction.setSelected(outlineOpen);String description=outlineOpen?"收起文档目录":"展开文档目录";outlineAction.setContentDescription(description);outlineAction.setTooltipText(description);}
 private void requestOutline(){if(!ready)return;if(sourceMode)snapshot(this::sourceOutline);else js("window.jian.outline&&window.jian.outline()");}
 private void sourceOutline(String text){
  headings.clear();Node root=Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build().parse(text);
  for(Node node=root.getFirstChild();node!=null&&headings.size()<2000;node=node.getNext())if(node instanceof Heading){HeadingItem item=new HeadingItem();item.level=((Heading)node).getLevel();StringBuilder name=new StringBuilder();node.accept(new AbstractVisitor(){@Override public void visit(Text t){name.append(t.getLiteral());}@Override public void visit(Code c){name.append(c.getLiteral());}});item.text=name.toString();if(!node.getSourceSpans().isEmpty())item.line=node.getSourceSpans().get(0).getLineIndex();item.key="line-"+item.line;headings.add(item);}renderOutline();
 }
 private void renderOutline(){
  if(outlineRows==null)return;outlineRows.removeAllViews();
  if(headings.isEmpty()){TextView empty=ToolUi.text(this,"没有标题",12);empty.setTextColor(ToolUi.MUTED);empty.setPadding(dp(10),dp(18),dp(10),0);outlineRows.addView(empty);return;}
  int min=6,hiddenBelow=7;for(HeadingItem h:headings)min=Math.min(min,h.level);
  for(int i=0;i<headings.size();i++){HeadingItem h=headings.get(i);if(h.level>hiddenBelow)continue;hiddenBelow=7;boolean children=i+1<headings.size()&&headings.get(i+1).level>h.level;
   LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(48));row.setPaddingRelative(dp((h.level-min)*8),0,0,0);if(h.key.equals(selectedHeading))row.setBackground(ToolUi.shape(this,DOCUMENT_FILL,12,0));
   View fold;if(children)fold=icon(collapsed.contains(h.key)?"chevron_right":"chevron_down","展开或折叠："+h.text,()->{if(!collapsed.add(h.key))collapsed.remove(h.key);renderOutline();});else{fold=new View(this);fold.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}row.addView(fold,new LinearLayout.LayoutParams(dp(48),dp(48)));
   final int ordinal=i;TextView label=action(h.text,"跳转到："+h.text,()->{selectedHeading=h.key;if(sourceMode)js("window.jian.jump("+Math.max(0,h.line)+")");else js("window.jian.jumpHeading("+JSONObject.quote(h.key)+","+ordinal+","+JSONObject.quote(h.text)+")");renderOutline();if(!wide)setOutlineOpen(false);});label.setGravity(Gravity.CENTER_VERTICAL);label.setTextSize(14);label.setSingleLine(false);label.setMaxLines(2);label.setEllipsize(android.text.TextUtils.TruncateAt.END);label.setSelected(h.key.equals(selectedHeading));label.setTextColor(h.key.equals(selectedHeading)?DOCUMENT_INK:ToolUi.TEXT_PRIMARY);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));outlineRows.addView(row);if(children&&collapsed.contains(h.key))hiddenBelow=h.level;
  }
 }

 private void pick(){if(busy)return;try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),OPEN);}catch(Exception e){ToolUi.error(this,"系统未提供文件选择窗口。");}}
 private void handle(Incoming incoming){
  Intent i=incoming.intent;
  if(ACTION_NEW_DOCUMENT.equals(i.getAction())){openInternalDraft(i,incoming.generation);return;}
  String taskId=taskId(i);
  Uri uri=i.getData();if(uri==null&&Intent.ACTION_SEND.equals(i.getAction()))uri=i.getParcelableExtra(Intent.EXTRA_STREAM);
  if(uri!=null){load(uri,taskId);session.completeIncoming(incoming.generation);return;}
  if(Intent.ACTION_SEND.equals(i.getAction())&&i.hasExtra(Intent.EXTRA_TEXT)){
   CharSequence text=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
   if(text!=null&&text.length()<=TextFiles.MAX_CHARS&&capacity()){
    retainTask(taskId);snapshot(s->{if(!session.isIncomingCurrent(incoming.generation))return;newDocument(text.toString(),null,"分享文字.md",true,taskId);finishIncoming(incoming.generation);});return;
   }
  }
  releaseTask(taskId);finishIncoming(incoming.generation);
 }
 private void finishIncoming(int generation){session.completeIncoming(generation);setBusy(false);}
 @Override protected void onNewIntent(Intent i){
  super.onNewIntent(i);setIntent(i);
  if(packRejected){rejectPendingTask(i);return;}
  retainTask(taskId(i));incomingQueue.add(new Intent(i));drainIncoming();
 }
 private void drainIncoming(){
  if(packRejected||busy||!ready||isDestroyed()||!session.owns(this))return;
  Incoming next=session.beginIncoming();if(next!=null){setBusy(true);handle(next);}
 }
 private void load(Uri uri,String taskId){
  setBusy(true);
  for(DocumentTab tab:tabs)if(uri.equals(tab.uri)){
   holdTask(tab,taskId);
   if(validTaskId(taskId)){tab.uri=null;tab.dirty=true;if(tab==current){document=null;dirty=true;}session.queueTaskRelease(taskId);}
   activate(tab);setBusy(false);
   return;
  }
  if(taskId!=null){DocumentTab held=taskTab(taskId);if(held!=null){session.queueTaskRelease(taskId);activate(held);setBusy(false);return;}}
  if(!capacity()){releaseTask(taskId);setBusy(false);return;}
  if(!"content".equals(uri.getScheme())&&!"file".equals(uri.getScheme())){ToolUi.error(this,"只支持本地文档。");releaseTask(taskId);setBusy(false);return;}
  if("file".equals(uri.getScheme()))try{if(!new File(uri.getPath()).getCanonicalPath().startsWith(Environment.getExternalStorageDirectory().getCanonicalPath()+"/"))throw new IOException();}catch(Exception e){ToolUi.error(this,"请通过系统文件选择器打开文档。");releaseTask(taskId);setBusy(false);return;}
  retainTask(taskId);
  PendingLoad pending=session.addLoad(uri,taskId);startLoad(pending);
 }
 private void startLoad(PendingLoad pending){
  int generation=session.beginLoadSnapshot(pending.id);if(generation<0)return;
  WorkspaceSession owner=session;Context context=getApplicationContext();
  snapshot(s->{
   if(!owner.owns(this)||!owner.markLoadReading(pending.id,generation))return;
   showStatus("正在读取…",StatusTone.WORKING);
   owner.io.execute(()->{
    String text=null,name=null,error=null;
    try(InputStream in=context.getContentResolver().openInputStream(pending.uri)){text=TextFiles.read(in);name=TextFiles.name(context,pending.uri);}
    catch(Exception e){error=e.getMessage()==null?"无法读取文档。":e.getMessage();}
    owner.completeLoad(pending.id,text,name,error);owner.notifyOwner();
   });
  });
 }
 private void onSessionUpdated(){
  if(session==null||!session.owns(this)||isDestroyed()||!ready)return;
  if(session.exitVersion!=0){
   if(session.exitVersion==Long.MAX_VALUE){captureExitSnapshot();return;}
   long requested=session.exitVersion;
   if(session.completedVersion<Math.max(requested,session.workspaceVersion)){setBusy(true);return;}
   session.exitVersion=0;
   if(session.workspaceFailure||session.persistedVersion<session.workspaceVersion||session.editGeneration!=session.exitEditGeneration){
    failureReported=true;setBusy(false);showStatus("草稿保存失败，尚未退出。内容仍在此页，请重试退出或先另存文件。",StatusTone.ERROR);return;
   }
   if(!session.hasPendingWork()){finish();return;}
   // A later incoming document must be consumed instead of discarded by this exit.
   setBusy(false);drainIncoming();return;
  }
  for(PendingLoad pending:session.loads()){
   int state; synchronized(session){state=pending.state;}
   if(state==PendingLoad.WAITING){setBusy(true);startLoad(pending);return;}
   if(state==PendingLoad.READING){setBusy(true);return;}
   session.removeLoad(pending.id);
   if(state==PendingLoad.READY)newDocument(pending.text,pending.uri,pending.name,false,pending.taskId);
   else{releaseTask(pending.taskId);ToolUi.error(this,pending.error);showStatus("无法读取文档，请重新选择。",StatusTone.ERROR);}
   setBusy(false);return;
  }
  PendingSave saved; synchronized(session){saved=session.pendingSave;}
  if(saved!=null){
   if(!saved.done){setBusy(true);return;}
   synchronized(session){session.pendingSave=null;}
   if(saved.error!=null){exitAfterSave=false;closeAfterSave=false;setBusy(false);showStatus(saved.error,StatusTone.ERROR);return;}
   for(DocumentTab tab:tabs)if(tab.id.equals(saved.tabId)){
    tab.uri=saved.uri;tab.name=saved.name;if(tab.text.equals(saved.text))tab.dirty=false;
    if(tab==current){document=tab.uri;filename=tab.name;dirty=tab.dirty;}
    persistWorkspace();setBusy(false);
    if(tab==current&&!tab.dirty&&!saved.close&&!saved.exit&&consoleDiagnostic==null)showStatus(documentStatus("已保存"),StatusTone.SUCCESS);else setStatus();
    if(!tab.dirty){if(saved.close){if(tab!=current)activate(tab);removeCurrentTab();}else if(saved.exit&&!session.hasPendingWork())requestDraftExit();}
    return;
   }
  }
  if(session.workspaceFailure&&!failureReported){failureReported=true;reportWorkspaceFailure();}
  if(!session.workspaceFailure)failureReported=false;
  setBusy(false);drainIncoming();
 }
 private void save(){beginSave(false,false,false);}
 private void beginSave(boolean forceNew,boolean exit,boolean close){
  if(busy)return;exitAfterSave=exit;closeAfterSave=close;setBusy(true);
  snapshot(text->{session.pendingSave=new PendingSave(current.id,text,exit,close);if(forceNew||document==null||checkUriPermission(document,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=PackageManager.PERMISSION_GRANTED)saveAs();else write(document,text,false);});
 }
 private void saveAs(){persistWorkspace();String name=filename.toLowerCase(Locale.ROOT).endsWith(".md")?filename:filename+".md";try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/markdown").putExtra(Intent.EXTRA_TITLE,name).putExtra(Intent.EXTRA_LOCAL_ONLY,true),SAVE_AS);}catch(Exception e){abortSave();ToolUi.error(this,"系统未提供保存窗口。");}}
 @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==MODEL_RESULT){receiveModelResult(result,data);return;}if(result!=RESULT_OK||data==null||data.getData()==null){if(request==SAVE_AS)abortSave();return;}Uri uri=data.getData();try{getContentResolver().takePersistableUriPermission(uri,data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));}catch(Exception ignored){}if(request==OPEN)load(uri,null);else if(request==SAVE_AS){if(session.pendingSave!=null)write(uri,session.pendingSave.text,true);else ToolUi.error(this,"保存请求已失效，草稿保留，请重新另存。");}}
 private void write(Uri uri,String text,boolean created){
  setBusy(true);showStatus("正在保存…",StatusTone.WORKING);
  WorkspaceSession owner=session;Context context=getApplicationContext();
  PendingSave operation=owner.pendingSave;if(operation==null)return;
  operation.uri=uri;operation.writing=true;
  owner.io.execute(()->{
   String error=null,name=null;
   try(OutputStream out=context.getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException();out.write(operation.text.getBytes(StandardCharsets.UTF_8));}
   catch(Exception e){error="保存失败，原草稿仍在，请尝试另存为。";if(created)try{android.provider.DocumentsContract.deleteDocument(context.getContentResolver(),uri);}catch(Exception ignored){}}
   if(error==null)name=TextFiles.name(context,uri);
   synchronized(owner){operation.name=name;operation.error=error;operation.done=true;}
   owner.notifyOwner();
  });
 }
 private void abortSave(){exitAfterSave=false;closeAfterSave=false;if(session!=null){session.exitVersion=0;session.exitGeneration++;exitSnapshotRequested=false;if(session.pendingSave!=null&&!session.pendingSave.writing)session.pendingSave=null;}setBusy(false);}
 private void setBusy(boolean value){busy=value;if(ready){js("window.jian.lock&&window.jian.lock("+value+")");if(value)hideKeyboard();}refresh();if(!value&&!incomingQueue.isEmpty())handler.post(this::drainIncoming);}
 private enum StatusTone { NORMAL, WORKING, SUCCESS, DIAGNOSTIC, ERROR }
 private void showStatus(String text,StatusTone tone){
  if(status==null)return;
  boolean error=tone==StatusTone.ERROR;
  boolean diagnostic=tone==StatusTone.DIAGNOSTIC||(tone==StatusTone.NORMAL&&consoleDiagnostic!=null);
  boolean details=error||diagnostic;
  statusError=error?text:null;
  boolean waiting=diagnostic||tone==StatusTone.WORKING,success=tone==StatusTone.SUCCESS;
  int foreground=error?ToolUi.ERROR:waiting?ToolUi.WARNING:success?ToolUi.SUCCESS:ToolUi.TEXT_SECONDARY;
  int background=error?ToolUi.ERROR_CONTAINER:waiting?ToolUi.WARNING_CONTAINER:success?ToolUi.SUCCESS_CONTAINER:ToolUi.SURFACE_GROUP;
  if(status.getCurrentTextColor()!=foreground||status.isClickable()!=details){
   status.setTextColor(foreground);status.setBackgroundColor(background);
   Drawable marker=details||success?AppIcons.drawable(this,details?"chevron_right":"check",foreground):null;
   if(marker!=null)marker.setBounds(0,0,dp(16),dp(16));
   status.setCompoundDrawablesRelative(success?marker:null,null,details?marker:null,null);
  }
  status.setAccessibilityLiveRegion(tone==StatusTone.NORMAL?View.ACCESSIBILITY_LIVE_REGION_NONE:View.ACCESSIBILITY_LIVE_REGION_POLITE);
  status.setText(text);status.setContentDescription(details?text+"，点击查看详情":null);status.setClickable(details);
  status.setFocusable(details);
  android.graphics.Paint.FontMetricsInt metrics=status.getPaint().getFontMetricsInt();
  int height=Math.max(dp(details?48:28),metrics.bottom-metrics.top+dp(4));
  if(status.getLayoutParams().height!=height)status.setLayoutParams(new LinearLayout.LayoutParams(-1,height));
 }
 private void showStatusDetails(){
  if(statusError!=null)new AlertDialog.Builder(this).setTitle("文档操作提示").setMessage(statusError).setPositiveButton("知道了",null).show();
  else showConsoleDetails();
 }
 private String documentStatus(String label){return (label.isEmpty()?"":label+" · ")+markdown.length()+" 字 · "+(sourceMode?"原文":"排版")+(consoleDiagnostic==null?"":" · 诊断("+consoleErrorCount+")");}
 private void setStatus(){showStatus(documentStatus(dirty?"未保存":document==null?"草稿":""),StatusTone.NORMAL);}
 private void refresh(){if(title==null)return;title.setText(filename);save.setEnabled(!busy&&ready);if(save.isActivated()!=dirty){save.setActivated(dirty);if(Build.VERSION.SDK_INT>=30)save.setStateDescription(dirty?"有未保存修改":null);}outlineAction.setEnabled(!busy&&ready);updateFormatState();syncCurrent();renderTabs();}
 private void exitDialog(boolean close){hideKeyboard();AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(close?"保存修改后关闭文档？":"保存修改后再退出？").setMessage(close?"这份文档还未保存到文件。关闭并放弃会删除此标签的临时修改。":"当前文档尚未保存到文件。现在退出会先保存本机草稿；保存失败将留在此页，方便重试或另存。").setNegativeButton(close?"关闭并放弃":"现在退出",(d,w)->{if(close)removeCurrentTab();else requestDraftExit();}).setPositiveButton(close?"保存并关闭":"保存并退出",(d,w)->beginSave(false,!close,close));if(close)dialog.setNeutralButton("取消",null);dialog.show();}
 private void requestDraftExit(){
  if(session==null||session.exitVersion!=0)return;
  session.exitGeneration++;session.exitVersion=Long.MAX_VALUE;captureExitSnapshot();
 }
 private void captureExitSnapshot(){
  if(exitSnapshotRequested||session.exitVersion!=Long.MAX_VALUE)return;
  exitSnapshotRequested=true;long generation=session.exitGeneration;
  setBusy(true);showStatus("正在保存本机草稿，成功后退出…",StatusTone.WORKING);
  snapshot(text->{
   exitSnapshotRequested=false;
   if(!session.owns(this)||session.exitGeneration!=generation||session.exitVersion!=Long.MAX_VALUE)return;
   session.exitEditGeneration=session.editGeneration;
   long version=persistWorkspace();session.exitVersion=version;
   if(version==0){setBusy(false);showStatus("草稿保存失败，尚未退出。内容仍在此页，请重试退出或先另存文件。",StatusTone.ERROR);}
  });
 }
 @Override public void onBackPressed(){if(packRejected){finish();return;}if(busy){Toast.makeText(this,"正在读写，请稍候",Toast.LENGTH_SHORT).show();return;}if(outlineOpen){setOutlineOpen(false);return;}if(toolPanelContainer.getVisibility()==View.VISIBLE){closeToolPanel();return;}if(searchBar.getVisibility()==View.VISIBLE){closeSearch();return;}snapshot(s->{if(dirty)exitDialog(false);else requestDraftExit();});}

 private boolean requireDocumentPack(){
  String version=ModuleDataStore.metadata(this,"documents").optString("version","");
  if(versionAtLeast(version,MIN_DOCUMENT_PACK_VERSION))return true;
  String detail=version.isEmpty()?"缺少“文档编辑”数据包。":"当前“文档编辑”数据包为 v"+version+"，低于所需的 v"+MIN_DOCUMENT_PACK_VERSION+"。";
  new AlertDialog.Builder(this).setTitle("需要更新文档数据包")
   .setMessage(detail+"\n\n请在主程序“模块管理器 → 文档编辑”中导入或更新 ZIP 数据包，然后重新打开。更新数据包不会删除本机草稿。")
   .setCancelable(false).setNegativeButton("返回",(d,w)->finish())
   .setPositiveButton("打开模块管理器",(d,w)->{try{startActivity(new Intent().setClassName(this,"cn.jianapp.ModuleManagerActivity"));}catch(Exception e){ToolUi.error(this,"无法打开模块管理器，请从简应用首页进入。");}finish();}).show();
  return false;
 }
 private void rejectPendingTask(Intent intent){String id=taskId(intent);if(id!=null)releaseTask(id);}
 private static boolean validTaskId(String value){return value!=null&&value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");}
 private static String taskId(Intent intent){if(intent==null)return null;String value=intent.getStringExtra(EXTRA_TASK_ID);return validTaskId(value)?value:null;}
 private DocumentTab taskTab(String id){if(id==null)return null;for(DocumentTab tab:tabs)if(id.equals(tab.taskId))return tab;return null;}
 private void retainTask(String id){if(validTaskId(id)&&session!=null)session.retainTask(id);}
 private void holdTask(DocumentTab tab,String id){
  if(tab==null||!validTaskId(id))return;
  if(tab.taskId!=null&&!tab.taskId.equals(id))releaseTask(tab.taskId);
  tab.taskId=id;retainTask(id);
 }
 private void releaseTask(String id){
  if(!validTaskId(id))return;
  if(session!=null)session.releaseTask(id);else try{ModuleRuntime.releaseTaskInput(id);}catch(RuntimeException ignored){}
 }
 private void openInternalDraft(Intent intent,int generation){
  String nonce=intent.getStringExtra(EXTRA_NEW_DRAFT);
  InternalDraft draft=session.activeDraft;
  if(draft==null){draft=nonce==null?null:internalDrafts.remove(nonce);if(draft!=null&&SystemClock.elapsedRealtime()-draft.createdAt>INTERNAL_DRAFT_TTL_MS)draft=null;session.activeDraft=draft;}
  if(draft==null){releaseTask(taskId(intent));ToolUi.error(this,"新建文档请求已失效，请返回工作台重试。");finishIncoming(generation);return;}
  if(draft.taskId==null)releaseTask(taskId(intent));
  if(draft.taskId!=null){DocumentTab held=taskTab(draft.taskId);if(held!=null){session.queueTaskRelease(draft.taskId);activate(held);finishIncoming(generation);return;}}
  if(!capacity()){releaseTask(draft.taskId);finishIncoming(generation);return;}
  retainTask(draft.taskId);
  InternalDraft prepared=draft;
  snapshot(s->{if(!session.isIncomingCurrent(generation))return;newDocument(prepared.text,null,prepared.name,!prepared.text.isEmpty(),prepared.taskId);finishIncoming(generation);});
 }
 private static void pruneInternalDrafts(){
  synchronized(internalDrafts){
   long now=SystemClock.elapsedRealtime();internalDrafts.entrySet().removeIf(entry->now-entry.getValue().createdAt>INTERNAL_DRAFT_TTL_MS);
   while(internalDrafts.size()>=MAX_INTERNAL_DRAFTS){Iterator<String> keys=internalDrafts.keySet().iterator();if(!keys.hasNext())break;keys.next();keys.remove();}
  }
 }
 static boolean versionAtLeast(String version,String minimum){
  try{
   String[] actual=version.split("\\.",-1),required=minimum.split("\\.",-1);if(actual.length!=3||required.length!=3)return false;
   for(int i=0;i<3;i++){int left=Integer.parseInt(actual[i]),right=Integer.parseInt(required[i]);if(left!=right)return left>right;}
   return true;
  }catch(RuntimeException invalid){return false;}
 }
 static String documentName(String raw){
  String name=raw==null?"":raw.trim().replaceAll("[\\p{Cntrl}\\p{Cf}\\\\/:*?\"<>|]+","_");if(name.isEmpty())name="新建文档";
  String lower=name.toLowerCase(Locale.ROOT);if(lower.endsWith(".markdown"))name=name.substring(0,name.length()-9)+".md";
  if(!name.toLowerCase(Locale.ROOT).endsWith(".md"))name+=".md";
  if(name.length()>MAX_NEW_NAME){int keep=MAX_NEW_NAME-3;if(Character.isHighSurrogate(name.charAt(keep-1))&&Character.isLowSurrogate(name.charAt(keep)))keep--;name=name.substring(0,keep).replaceAll("[ .]+$","")+".md";}
  return name;
 }

 private long persistWorkspace(){
  if(session==null||current==null||!session.owns(this))return 0;
  handler.removeCallbacks(persist);syncCurrent();
  try{
   JSONObject root=new JSONObject();root.put("format",1);root.put("active",current.id);JSONArray array=new JSONArray();
   for(DocumentTab tab:tabs){JSONObject item=new JSONObject();item.put("id",tab.id);item.put("text",tab.text);item.put("name",tab.name);item.put("dirty",tab.dirty);item.put("view",tab.view);if(tab.uri!=null)item.put("uri",tab.uri.toString());array.put(item);}
   root.put("tabs",array);byte[] bytes=root.toString().getBytes(StandardCharsets.UTF_8);
   WorkspaceSession owner=session;AtomicFile target=workspace;long version=owner.beginPersist();
   owner.io.execute(()->{
    FileOutputStream out=null;
    try{out=target.startWrite();out.write(bytes);target.finishWrite(out);owner.persisted(version);}
    catch(Exception e){if(out!=null)target.failWrite(out);owner.failedPersist(version);}
    owner.notifyOwner();
   });
   return version;
  }catch(Exception invalid){session.persistFailed();reportWorkspaceFailure();return 0;}
 }
 private void reportWorkspaceFailure(){if(isDestroyed()||status==null)return;showStatus("本机草稿写入失败，请保留页面并先另存文件。",StatusTone.ERROR);}
 private JSONObject readJson(AtomicFile file,int max)throws Exception{try(InputStream in=file.openRead();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){if(out.size()+n>max)throw new IOException();out.write(buf,0,n);}return new JSONObject(out.toString("UTF-8"));}}
 private void restoreWorkspace(){
  try{JSONObject root=readJson(workspace,32*1024*1024);JSONArray array=root.getJSONArray("tabs");String selected=root.optString("active");for(int i=0;i<array.length()&&i<MAX_TABS;i++){JSONObject obj=array.getJSONObject(i);String text=obj.getString("text");if(text.length()>TextFiles.MAX_CHARS)continue;DocumentTab tab=new DocumentTab();tab.id=obj.optString("id",tab.id);tab.text=text;tab.name=obj.optString("name","未命名.md");tab.dirty=obj.optBoolean("dirty");tab.view=obj.optJSONObject("view")==null?new JSONObject():obj.optJSONObject("view");if(obj.has("uri"))tab.uri=Uri.parse(obj.getString("uri"));tabs.add(tab);if(tab.id.equals(selected))current=tab;}if(!tabs.isEmpty()){if(current==null)current=tabs.get(0);return;}}catch(Exception ignored){}
  try{JSONObject old=readJson(new AtomicFile(new File(getFilesDir(),"markdown-draft.json")),2*1024*1024);String text=old.getString("text");if(text.length()<=TextFiles.MAX_CHARS){DocumentTab tab=new DocumentTab();tab.text=text;tab.name=old.optString("name","未命名.md");tab.dirty=old.optBoolean("dirty");if(old.has("uri"))tab.uri=Uri.parse(old.getString("uri"));tabs.add(tab);current=tab;}}catch(Exception ignored){}
 }
 @Override protected void onResume(){super.onResume();foreground=true;}
 @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(modelRequestId!=null)state.putString("modelRequestId",modelRequestId);}
 @Override protected void onPause(){foreground=false;if(!packRejected){if(ready&&!busy)snapshot(s->{});else persistWorkspace();}super.onPause();}
 @Override protected void onDestroy(){
  handler.removeCallbacksAndMessages(null);
  WorkspaceSession owner=session;
  if(owner!=null){
   if(owner.owns(this))syncCurrent();owner.detach(this);
   if(!retainedSession&&!isChangingConfigurations()){
    // The shared queue drains open readers/writers before deleting task inputs.
    if(isFinishing())owner.io.execute(owner::finishReleaseAll);
    owner.io.shutdown();
   }
  }
  if(editor!=null){editor.removeJavascriptInterface("Jian");if(editor.getParent() instanceof ViewGroup)((ViewGroup)editor.getParent()).removeView(editor);editor.destroy();}
  super.onDestroy();
 }
}



