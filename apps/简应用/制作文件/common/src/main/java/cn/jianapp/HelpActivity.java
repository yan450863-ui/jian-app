package cn.jianapp;
import android.app.*;import android.content.*;import android.os.*;import android.widget.*;import java.io.*;
public final class HelpActivity extends Activity {
 static void open(Activity a){a.startActivity(new Intent(a,HelpActivity.class).putExtra("tool",a.getClass().getSimpleName()));}
 @Override public void onCreate(Bundle b){super.onCreate(b);if(getIntent().getBooleanExtra("licenses",false)){licenses();return;}LinearLayout p=ToolUi.page(this,"使用帮助");String key=getIntent().getStringExtra("tool"),text;
 switch(key==null?"":key){
 case "BiliActivity":text="登录后可解析账号有权观看的普通投稿视频。截图二维码，在 B 站扫一扫中从相册扫描并确认后返回。长按输入框粘贴链接，解析后可选择分 P、清晰度和保存文件夹。点击封面放大。\n\n支持 H.264 / AAC；不支持直播、番剧、DRM、试看、字幕、批量和断点续传。下载时保持页面打开，内部空间建议留出源视频约 2.2 倍加 64 MB，目标另需一个 MP4。删除数据包保留本机登录状态；卸载主程序会清除。";break;
 case "MarkdownActivity":text="上方标签切换文档，＋ 新建独立临时草稿，× 关闭单个标签；最多同时打开 20 份。外部 MD 直接进入新标签，同一文件已打开时切回原标签，保留未保存修改。\n\n底部常用栏提供撤销、重做、标题、加粗、斜体、列表和插入。先选中文字或把光标放在正文，再点格式按钮；选中的格式会突出显示。标题和插入会展开工具面板，正文保留更多空间。原文模式下可使用排版、复制和查找。新建、打开、另存为、原文切换、导出 PDF 和帮助也可从右上角更多菜单进入。\n\n查找栏显示当前结果和总数，可连续跳到上一处、下一处；没有结果会明确提示。目录支持标题层级展开、折叠和跳转，宽屏可与正文并排。切换标签和重新打开工作区会尝试恢复阅读位置、光标及原文 / 排版模式；撤销历史只在有限的当前会话内保留，不是长期备份。\n\n返回退出时可选“现在退出”或“保存并退出”；现在退出会保留本机草稿。关闭未保存标签时则明确提供“关闭并放弃”“保存并关闭”和“取消”，放弃会移除该标签的修改。保存取消或失败时不会退出，其他标签草稿分别保留。\n\n完全本地，不访问文中网络地址或执行脚本，不加载外部图片。卸载主程序会删除草稿，删除数据包保留草稿。单份支持 1 MB / 20 万字符，UTF-8 或带 BOM 的 UTF-16，保存统一 UTF-8。需要较新的系统 WebView；临时共享 URI 可能失效，重要内容请另存文件。当前标签不自动监测其他软件的文件修改。";break;
 case "M3u8Activity":text="选择包含 M3U8 与全部视频分段的本地文件夹，选择清单，转换并保存。支持 TS、fMP4、字节范围和附带本地密钥的 AES-128。\n\n完全离线，不重新编码。不支持网络清单、直播、主清单、独立音轨或 DRM。保持页面打开，内部空间预留输入约 2.2 倍加 64 MB，输出另需一个 MP4。";break;
 case "ExportApkActivity":text="搜索已安装应用，选择并保存安装文件。单 APK 原样导出，拆分应用打包为 APKS，需用 SAI 等拆分安装工具恢复。\n\n不含账号、聊天记录、游戏数据或额外资源。保留原签名，只含当前设备已安装组件，不保证跨设备安装。大文件导出时保持页面打开。";break;
 case "PlayerEntryActivity":text="使用原简播放 v0.8.3 的播放功能，界面参考 Just Player。点击中间按钮播放或暂停，底部可选择其他视频、比例、倍速和横竖屏；更多菜单提供长按倍数、双击跳转秒数、后台播放和文件位置。\n\n左右双击快退 / 快进；长按右侧加速，长按左侧快退；横向拖动调整进度，左侧上下调亮度、右侧调音量，双指缩放和移动画面。支持完整画面、裁切、16:9、4:3、拉伸五种比例。\n\n本地播放无需联网，格式受设备解码能力影响；此版没有 Just Player 的外挂字幕选择、画中画和锁定。临时分享文件可能无法继续上次播放。文件位置只能在来源提供足够权限时定位，无法保证进入其他应用的私有目录。删除模块保留播放设置、文档和视频。";break;
 case "MainActivity":text="离线转换 DOC / DOCX 为 PDF，支持查看、保存和分享。文件上限 100 MB，密码保护和损坏文件可能失败，字体及复杂排版可能与 Word 不同，请核对。使用时保持页面打开。";break;
 case "IncomingFileActivity":text="接收其他应用提供的本地文件，可以另存副本、尝试定位或打开对应模块。来源应用必须提供系统打开或分享入口并授予访问权限。\n\n私有目录和临时 URI 通常不能定位真实路径。另存不会删除或移动原文件。";break;
 default:text="功能代码随主程序提供，ZIP 数据包保存引擎和资源。\n\n进入模块管理器，导入单个 ZIP 或功能合集，勾选需要的功能后启用；不会安装额外应用。每个数据包有独立版本号，可用新版 ZIP 更新。删除数据包会停用功能、删除引擎和资源，保留设置及用户保存的文件。\n\n已载入的原生引擎更新后需关闭简应用并重新打开。修改主程序代码仍需更新主程序，其他数据包不用重装。\n\n不提供模块联网下载。B 站功能需要联网，其余本地工具可离线使用。条码扫描和文字识别已移除，旧的独立模块 APK 不再使用，可在系统设置中自行卸载。";
 }TextView body=ToolUi.text(this,text,14);body.setTextIsSelectable(true);ToolUi.add(this,p,body,20);ToolUi.add(this,p,ToolUi.button(this,"开源组件与许可",()->startActivity(new Intent(this,HelpActivity.class).putExtra("licenses",true))),22);}

 private void licenses(){
  String path=getIntent().getStringExtra("licensePath");
  LinearLayout page=ToolUi.page(this,path==null?"开源声明":"完整许可");
  if(path==null){
   String summary="感谢以下开源项目：\n\nMuya / MarkText · 文档编辑（MIT）\nLibreOffice · Word 转 PDF（MPL 2.0 等）\nFFmpegKit / FFmpeg · 视频合并（LGPL）\nyt-dlp · B 站解析参考（Unlicense）\nAndroidX Media3 · 播放引擎（Apache 2.0）\nJust Player · 播放界面参考（Unlicense）\nZXing · 登录二维码生成（Apache 2.0）\nCommonMark · Markdown 解析（BSD）\nLucide · 界面图标（ISC）\n\n播放器功能来自我们自己的简播放。其他依赖与完整版权声明可按需查看。";
   TextView body=ToolUi.text(this,summary,14);body.setTextIsSelectable(true);ToolUi.add(this,page,body,20);
   ToolUi.add(this,page,ToolUi.button(this,"查看完整许可",()->openLicense("licenses")),20);return;
  }
  if(!path.equals("licenses")&&!path.startsWith("licenses/")||path.contains("..")||path.contains("\\")){finish();return;}
  try{
   String[] names=getAssets().list(path);
   if(names!=null&&names.length>0){
    ToolUi.add(this,page,ToolUi.text(this,"选择组件或文件查看原文",14),16);
    java.util.Arrays.sort(names);
    for(String name:names){String next=path+"/"+name;ToolUi.add(this,page,ToolUi.button(this,label(name),()->openLicense(next)),10);}
   }else{
    try(InputStream in=getAssets().open(path);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
     byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1){if(bytes.size()+n>4*1024*1024)throw new IOException();bytes.write(buffer,0,n);}
     String content=bytes.toString("UTF-8");TextView body=ToolUi.text(this,"",13);
     body.setText(path.endsWith(".html")?android.text.Html.fromHtml(content,android.text.Html.FROM_HTML_MODE_LEGACY):content);body.setTextIsSelectable(true);ToolUi.add(this,page,body,18);
    }
   }
  }catch(Exception e){ToolUi.add(this,page,ToolUi.text(this,"暂时无法读取此文件，请查看随源码提供的许可材料。",14),20);}
 }
 private void openLicense(String path){startActivity(new Intent(this,HelpActivity.class).putExtra("licenses",true).putExtra("licensePath",path));}
 private String label(String name){switch(name){case "documents":return "文档编辑";case "pdf":return "Word 转 PDF";case "video":return "视频转 MP4";case "bili":return "B 站下载";case "player":return "播放器";case "commonmark":return "CommonMark";case "lucide":return "Lucide 图标";default:return name;}}
}


