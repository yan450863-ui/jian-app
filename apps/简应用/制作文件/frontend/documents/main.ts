// Muya remains the offline editor. The host owns document I/O and the workspace.
import { Muya, zhCN, CodeBlockLanguageSelector, PreviewToolBar } from '@muyajs/core';
import './paper.css';

declare global { interface Window { Jian:any; jian:any } }
type Cursor={anchor:{line:number;ch:number}|null;focus:{line:number;ch:number}|null};
type ViewState={sourceMode:boolean;scroll:number;sourceScroll:number;start:number;end:number;cursor:Cursor|null};
type Session={text:string;history:unknown;sourceUndo:SourceEdit[];sourceRedo:SourceEdit[]};
type SourceEdit={text:string;start:number;end:number};
let editor:Muya|null=null,token='',tabId='',sourceMode=false,loading=false,locked=false,revision=0;
let outlineTimer:ReturnType<typeof setTimeout>|undefined,stateTimer:ReturnType<typeof setTimeout>|undefined;
let host=document.getElementById('editor')!;
const source=document.getElementById('source') as HTMLTextAreaElement;
const sessions=new Map<string,Session>();
let lastRange:Range|null=null,lastSelection:any=null,lastCursor:Cursor|null=null;
let restoringSelection=false;
let sourceSelection={start:0,end:0},sourceUndo:SourceEdit[]=[],sourceRedo:SourceEdit[]=[];
let sourcePrevious:SourceEdit={text:'',start:0,end:0};
let query='',searchIndex=-1,sourceMatches:number[]=[],lastPayload:any=null;
const HEADINGS='.mu-container > h1, .mu-container > h2, .mu-container > h3, .mu-container > h4, .mu-container > h5, .mu-container > h6';
Muya.use(CodeBlockLanguageSelector);Muya.use(PreviewToolBar);

function text(){if(sourceMode)return source.value;editor?.flush();return editor?.getMarkdown()??'';}
function rememberSelection(){
 if(loading||restoringSelection)return;
 if(sourceMode){sourceSelection={start:source.selectionStart,end:source.selectionEnd};return;}
 const selection=document.getSelection();
 if(!selection?.rangeCount||!selection.anchorNode||!host.contains(selection.anchorNode))return;
 try{
  lastRange=selection.getRangeAt(0).cloneRange();
  const value=editor?.editor.selection.getSelection();if(value)lastSelection=value;
 }catch{}
}
function restoreSelection(){
 if(!editor)return;
 const range=lastRange?.cloneRange(),saved=lastSelection,cursor=lastCursor,sourceRange={...sourceSelection};
 restoringSelection=true;
 try{
  if(sourceMode){source.focus({preventScroll:true});source.setSelectionRange(sourceRange.start,sourceRange.end);return;}
  host.focus({preventScroll:true});
  if(range&&range.startContainer.isConnected&&range.endContainer.isConnected){
   const selection=document.getSelection();selection?.removeAllRanges();selection?.addRange(range);
   const live=editor.editor.selection.getSelection();
   if(live){editor.editor.selection.setSelection(live.anchor,live.focus);editor.editor.activeContentBlock=live.focus.block;return;}
  }
  if(saved){editor.editor.selection.setSelection(saved.anchor,saved.focus);editor.editor.activeContentBlock=saved.focus.block;return;}
  if(cursor?.anchor&&cursor.focus)editor.setCursorByOffset(cursor);
 }catch{lastSelection=null;}
 finally{restoringSelection=false;}
}
function viewState():ViewState{
 rememberSelection();if(!sourceMode)try{lastCursor=editor?.getCursorOffset()??lastCursor;}catch{}
 return {sourceMode,scroll:window.scrollY,sourceScroll:source.scrollTop,start:source.selectionStart,end:source.selectionEnd,cursor:lastCursor};
}
function saveSession(){
 if(!editor||!tabId)return;
 try{
  const value=text();let history:unknown=null;
  // A source draft can differ from the last rendered tree: that tree's old
  // operations must never be restored onto a different Markdown document.
  if(!sourceMode||editor.getMarkdown()===value){const candidate=editor.getHistory();if(JSON.stringify(candidate).length<=300000)history=candidate;}
  sessions.delete(tabId);sessions.set(tabId,{text:value,history,sourceUndo,sourceRedo});
  while(sessions.size>8)sessions.delete(sessions.keys().next().value!);
 }catch{sessions.delete(tabId);}
}
function outline(){if(!editor||sourceMode)return;editor.flush();window.Jian?.outline?.(token,JSON.stringify(editor.getTOC()));}
function changed(){
 if(loading)return;revision++;window.Jian?.changed(token,text(),revision);
 clearTimeout(outlineTimer);outlineTimer=setTimeout(outline,250);scheduleState();if(query)runSearch(query,'refresh');
}
function scheduleState(payload?:unknown){if(payload)lastPayload=payload;clearTimeout(stateTimer);stateTimer=setTimeout(reportState,60);}
function reportState(){
 if(!editor||loading)return;
 const payload=lastPayload??{},formats=(payload.formats??[]).map((f:any)=>typeof f==='string'?f:f.type),affiliation=payload.affiliation??[];
 const heading=affiliation.find((a:any)=>/^h[1-6]$/.test(a.type));const history=editor.editor.history as any;
 window.Jian?.formatState?.(token,JSON.stringify({source:sourceMode,bold:!sourceMode&&formats.includes('strong'),italic:!sourceMode&&formats.includes('em'),heading:heading?Number(heading.type.slice(1)):0,list:affiliation.some((a:any)=>a.type==='ul'||a.type==='ol'),undo:sourceMode?sourceUndo.length>0:!!history.canUndo(),redo:sourceMode?sourceRedo.length>0:!!history.canRedo()}));
}
function boot(value:string,nextToken:string,state:Partial<ViewState>={},nextTab=''){
 loading=true;clearTimeout(outlineTimer);clearTimeout(stateTimer);
 try{
  token=nextToken;tabId=nextTab;revision=0;sourceMode=false;locked=false;lastRange=null;lastSelection=null;lastCursor=state.cursor??null;lastPayload=null;query='';searchIndex=-1;
  source.hidden=true;source.disabled=false;host.hidden=false;host.inert=false;
  if(editor){editor.setContent(value,false);editor.clearHistory();}
  else{
   editor=new Muya(host,{markdown:value,fontSize:16,lineHeight:1.8,editorFontFamily:'sans-serif',locale:{...zhCN,resource:{...zhCN.resource,'Type / to insert...':'开始书写…'}},frontMatter:true,math:true,footnote:true,disableHtml:true,spellcheckEnabled:false,hideLinkPopup:true,clipboardText:async()=>window.Jian?.clipboard(token)??''});
   host=editor.domNode;editor.init();editor.on('content-change',changed);editor.on('selection-change',(payload:unknown)=>{rememberSelection();scheduleState(payload);});
  }
  const session=sessions.get(tabId);sourceUndo=[];sourceRedo=[];
  if(session?.text===value){try{if(session.history)editor.setHistory(session.history as any);sourceUndo=session.sourceUndo;sourceRedo=session.sourceRedo;}catch{editor.clearHistory();}}
  sourceMode=!!state.sourceMode;
  if(sourceMode){source.value=value;host.hidden=true;source.hidden=false;source.setSelectionRange(Math.min(value.length,state.start??0),Math.min(value.length,state.end??0));sourceSelection={start:source.selectionStart,end:source.selectionEnd};sourcePrevious={text:value,...sourceSelection};}
  else if(lastCursor?.anchor&&lastCursor.focus){editor.setCursorByOffset(lastCursor);rememberSelection();}
  editor.blur();source.blur();window.scrollTo(0,Math.max(0,state.scroll??0));source.scrollTop=Math.max(0,state.sourceScroll??0);
  setTimeout(()=>{if(token!==nextToken)return;window.scrollTo(0,Math.max(0,state.scroll??0));source.scrollTop=Math.max(0,state.sourceScroll??0);},60);
  window.Jian?.loaded(token);
 }catch{window.Jian?.failed('文档编辑器启动失败，请更新系统 WebView 后重试。');}
 finally{loading=false;scheduleState();}
}
function pushSourceUndo(){if(sourcePrevious.text===source.value)return;sourceUndo.push(sourcePrevious);if(sourceUndo.length>40)sourceUndo.shift();while(sourceUndo.reduce((n,s)=>n+s.text.length,0)>800000)sourceUndo.shift();sourceRedo=[];}
function sourceEdit(value:SourceEdit){source.value=value.text;source.setSelectionRange(value.start,value.end);sourceSelection={start:value.start,end:value.end};sourcePrevious={...value};changed();}
function sourceHistory(redo:boolean){const from=redo?sourceRedo:sourceUndo,to=redo?sourceUndo:sourceRedo,value=from.pop();if(!value)return;to.push({text:source.value,start:source.selectionStart,end:source.selectionEnd});sourceEdit(value);}
function command(kind:string,arg=''){
 if(!editor||locked)return;if(sourceMode&&kind!=='source'&&kind!=='undo'&&kind!=='redo'){window.Jian?.info('此操作适用于排版模式');return;}
 try{
  if(kind==='source'){
   const previous=text();rememberSelection();
   if(!sourceMode){lastCursor=editor.getCursorOffset()??lastCursor;source.value=previous;sourceMode=true;host.hidden=true;source.hidden=false;const endpoint=lastCursor?.focus;const lines=previous.split('\n');const at=endpoint?lines.slice(0,endpoint.line).join('\n').length+(endpoint.line>0?1:0)+endpoint.ch:0;source.setSelectionRange(at,at);sourceSelection={start:at,end:at};sourcePrevious={text:previous,start:at,end:at};source.focus();}
   else{const raw=source.value,before=raw.slice(0,source.selectionEnd),lines=before.split('\n'),point={line:lines.length-1,ch:lines[lines.length-1].length};sourceMode=false;editor.replaceContent(raw);source.hidden=true;host.hidden=false;editor.focus();lastRange=null;lastSelection=null;lastCursor={anchor:point,focus:point};editor.setCursorByOffset(lastCursor,raw);rememberSelection();}
   if(text()!==previous)changed();reportState();return;
  }
  if(sourceMode){sourceHistory(kind==='redo');return;}
  restoreSelection();switch(kind){case 'undo':editor.undo();break;case 'redo':editor.redo();break;case 'format':editor.format(arg);break;case 'paragraph':editor.updateParagraph(arg);break;case 'table':editor.createTable({rows:3,columns:3});break;}
  rememberSelection();changed();
 }catch{window.Jian?.info('请先点选正文或文字，再使用此操作');}
}
function lock(value:boolean){locked=value;host.inert=value;source.disabled=value;if(value){rememberSelection();editor?.blur();source.blur();}}
function copySelection(){
 if(locked||loading)return;
 try{
  if(sourceMode){const value=source.value.slice(source.selectionStart,source.selectionEnd);if(!value)window.Jian?.info('请先选中要复制的文字');else window.Jian?.copy(token,value);return;}
  rememberSelection();const selection=document.getSelection();const value=selection?.toString()??'';
  if(!value)window.Jian?.info('请先选中要复制的文字');else window.Jian?.copy(token,value);
 }catch{window.Jian?.info('复制失败，请重新选择文字');}
}
function pasteSelection(){
 if(!editor||locked||loading)return;
 try{
  const value=window.Jian?.clipboard(token);if(!value)return;
  if(value.length>200000||text().length+value.length>200000){window.Jian?.info('粘贴后会超过 20 万字符上限');return;}
  if(sourceMode){const start=source.selectionStart,end=source.selectionEnd;sourceEdit({text:source.value.slice(0,start)+value+source.value.slice(end),start:start+value.length,end:start+value.length});source.focus();return;}
  restoreSelection();editor.paste(value);rememberSelection();changed();
 }catch{window.Jian?.info('无法粘贴到当前位置，请先点选正文文字');}
}
function snapshot(request:number){const state=viewState();saveSession();const value=text();if(window.Jian?.capture)window.Jian.capture(token,request,value,JSON.stringify(state));else window.Jian?.snapshot(token,request,value);}
function jump(line:number){if(sourceMode){const at=source.value.split('\n').slice(0,line).join('\n').length+(line>0?1:0);source.setSelectionRange(at,at);sourceSelection={start:at,end:at};const rowHeight=parseFloat(getComputedStyle(source).lineHeight)||28;source.scrollTop=Math.max(0,line*rowHeight-32);}else editor?.setCursorByOffset({anchor:{line,ch:0},focus:{line,ch:0}});}
function jumpHeading(slug:string,ordinal=-1,title=''){
 if(!editor)return;rememberSelection();editor.blur();editor.flush();const toc=editor.getTOC();let index=toc.findIndex(item=>item.slug===slug);if(index<0&&ordinal>=0&&toc[ordinal]?.content===title)index=ordinal;if(index<0)return;editor.ensureMountedThrough(toc[index].index);
 const navigate=()=>{const target=host.querySelectorAll(HEADINGS)[index];if(target){target.scrollIntoView({block:'start',behavior:'auto'});target.classList.add('outline-target');setTimeout(()=>target.classList.remove('outline-target'),1200);return true;}return false;};if(!navigate())setTimeout(navigate,60);
}
function reportSearch(total:number){window.Jian?.searchState?.(token,searchIndex<0?0:searchIndex+1,total);}
function runSearch(value:string,direction='new'){
 if(!editor)return;const previous=query;query=value;if(!value){if(!sourceMode)editor.search('',{isRegexp:false,selectHighlight:false});searchIndex=-1;sourceMatches=[];reportSearch(0);return;}
 if(sourceMode){
  sourceMatches=[];let at=source.value.indexOf(value);while(at>=0&&sourceMatches.length<10000){sourceMatches.push(at);at=source.value.indexOf(value,at+Math.max(1,value.length));}if(!sourceMatches.length){searchIndex=-1;reportSearch(0);return;}
  if(previous!==value||direction==='new')searchIndex=0;else if(direction==='previous')searchIndex=(searchIndex-1+sourceMatches.length)%sourceMatches.length;else if(direction==='next')searchIndex=(searchIndex+1)%sourceMatches.length;
  searchIndex=Math.max(0,Math.min(searchIndex,sourceMatches.length-1));at=sourceMatches[searchIndex];source.setSelectionRange(at,at+value.length);sourceSelection={start:at,end:at+value.length};source.scrollTop=Math.max(0,(source.value.slice(0,at).split('\n').length-1)*28-40);reportSearch(sourceMatches.length);
 }else{
  let state:any;if(previous!==value||direction==='new'||direction==='refresh')state=editor.search(value,{isRegexp:false,highlightIndex:direction==='refresh'?searchIndex:0,selectHighlight:false});else state=editor.find(direction==='previous'?'previous':'next');searchIndex=state.index;reportSearch(state.matches.length);
 }
}
source.addEventListener('input',()=>{pushSourceUndo();sourcePrevious={text:source.value,start:source.selectionStart,end:source.selectionEnd};rememberSelection();changed();});
source.addEventListener('select',rememberSelection);source.addEventListener('keyup',rememberSelection);
document.addEventListener('selectionchange',()=>{if(!loading){rememberSelection();scheduleState();}});
document.addEventListener('click',event=>{if((event.target as Element)?.closest?.('a'))event.preventDefault();},true);
window.jian={boot,command,lock,outline,jump,jumpHeading,rememberSelection,copySelection,pasteSelection,getMarkdown:text,snapshot,viewState,search:runSearch,reportState,forgetSession:(id:string)=>sessions.delete(id)};
window.Jian?.ready();
