package cn.jianapp;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

/** Bilibili-only HTTP client. WBI signing adapted from yt-dlp (Unlicense), see assets/licenses/bili. */
final class BiliClient {
    static final String UA="Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    // Media CDN rejects the API's mobile UA for some public streams. Keep the
    // desktop media UA verified against BILIBILIAS 3.1.0; API requests stay mobile.
    static final String MEDIA_UA="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Ubuntu Chromium/70.0.3538.77 Chrome/70.0.3538.77 Safari/537.36";
    static final long MAX_BYTES=8L*1024*1024*1024;
    static final int[] MIX={46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52};
    final AtomicBoolean cancelled=new AtomicBoolean();
    private volatile HttpURLConnection active;
    private String cookie;
    private String mixin;
    private String referer="https://www.bilibili.com/";
    private String deviceCookie="";
    private boolean deviceReady;
    BiliClient(String cookie){this.cookie=cookie;}
    void cancel(){cancelled.set(true);HttpURLConnection c=active;if(c!=null)c.disconnect();}
    void check(){if(cancelled.get()||Thread.currentThread().isInterrupted())throw new CancellationException();}
    static final class Reply{JSONObject json;Map<String,List<String>> headers;Reply(JSONObject j,Map<String,List<String>> h){json=j;headers=h;}}
    static final class Link{String bvid;long aid;int page=1;String url;}
    static final class Part{long cid;int number;String title;double seconds;public String toString(){return "P"+number+" · "+title;}}
    static final class Video{String bvid,title,cover;List<Part> parts=new ArrayList<>();}
    static final class Format{
        int quality,width,height;String label;List<String> video=new ArrayList<>(),audio=new ArrayList<>();long estimate;double seconds;
        public String toString(){return label+(width>0?" · "+width+"×"+height:"");}
    }
    static final class Qr{String key,url;Qr(String k,String u){key=k;url=u;}}
    static final class Poll{int code;String cookie;Poll(int c,String s){code=c;cookie=s;}}
    static String enc(String s){try{return URLEncoder.encode(s,"UTF-8");}catch(UnsupportedEncodingException e){throw new AssertionError(e);}}
    static String query(Map<String,String> params){StringBuilder b=new StringBuilder();for(Map.Entry<String,String> e:params.entrySet()){if(b.length()>0)b.append('&');b.append(enc(e.getKey())).append('=').append(enc(e.getValue()));}return b.toString();}
    static String md5(String s)throws Exception{StringBuilder b=new StringBuilder();for(byte x:MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)))b.append(String.format(Locale.ROOT,"%02x",x&255));return b.toString();}
    static String mixinKey(String lookup)throws IOException{if(lookup.length()<64)throw new IOException("B 站签名信息不完整，请稍后重试。");StringBuilder b=new StringBuilder();for(int n:MIX)b.append(lookup.charAt(n));return b.substring(0,32);}
    static String signedQuery(Map<String,String> params,String key,long now)throws Exception{
        TreeMap<String,String> p=new TreeMap<>(params);p.put("wts",Long.toString(now));p.replaceAll((k,v)->v.replaceAll("[!'()*]",""));
        String q=query(p);return q+"&w_rid="+md5(q+key);
    }
    static boolean biliHost(String h){return h!=null&&(h.equals("bilibili.com")||h.endsWith(".bilibili.com")||h.equals("b23.tv"));}
    static boolean mediaHost(String h){return h!=null&&(h.endsWith(".bilivideo.com")||h.endsWith(".bilivideo.cn")||h.endsWith(".bilivideo.net"));}
    static URL checkedUrl(String text,boolean media)throws Exception{
        URL u=new URL(text.startsWith("http://")?"https://"+text.substring(7):text);
        if(!u.getProtocol().equals("https")||u.getUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443)||!(media?mediaHost(u.getHost().toLowerCase(Locale.ROOT)):biliHost(u.getHost().toLowerCase(Locale.ROOT))))
            throw new IOException(media?"视频地址不是受支持的 B 站 HTTPS 地址。":"请使用 B 站视频链接或 BV / av 号。");
        return u;
    }
    private HttpURLConnection open(URL url,boolean api)throws Exception{
        check();HttpURLConnection c=(HttpURLConnection)url.openConnection();active=c;c.setConnectTimeout(15000);c.setReadTimeout(15000);c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent",api?UA:MEDIA_UA);c.setRequestProperty("Referer",api?"https://www.bilibili.com/":referer);c.setRequestProperty("Accept-Encoding","identity");
        if(api&&(url.getHost().equals("api.bilibili.com")||url.getHost().equals("passport.bilibili.com"))){String value=cookie+(cookie.isEmpty()||deviceCookie.isEmpty()?"":"; ")+deviceCookie;if(!value.isEmpty())c.setRequestProperty("Cookie",value);}
        return c;
    }
    private HttpURLConnection response(URL u,boolean media)throws Exception{
        for(int i=0;i<6;i++){
            HttpURLConnection c=open(u,!media);int code=c.getResponseCode();
            if(code>=300&&code<=399){String loc=c.getHeaderField("Location");c.disconnect();if(loc==null)throw new IOException("B 站返回了无效的跳转地址。");u=checkedUrl(new URL(u,loc).toString(),media);continue;}
            if(code!=200&&!(media&&code==206)){c.disconnect();throw new IOException((code==403||code==412?"B 站暂时拒绝了请求，请稍后重试，或扫码登录后重新解析。":"网络请求失败，请检查网络后重试。")+"（HTTP "+code+"）");}
            if(code==206){String range=c.getHeaderField("Content-Range");Matcher m=Pattern.compile("bytes 0-([0-9]+)/([0-9]+)").matcher(range==null?"":range);if(!m.matches()||Long.parseLong(m.group(1))+1!=Long.parseLong(m.group(2))){c.disconnect();throw new IOException("服务器仅返回了部分视频，请重新解析后重试。");}}return c;
        }throw new IOException("链接跳转次数过多。");
    }
    Reply request(String url)throws Exception{
        HttpURLConnection c=response(checkedUrl(url,false),false);
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1){check();if(out.size()+n>4*1024*1024)throw new IOException("B 站返回的数据过大。");out.write(b,0,n);}
            try{return new Reply(new JSONObject(out.toString("UTF-8")),c.getHeaderFields());}catch(JSONException e){throw new IOException("B 站没有返回有效数据，可能需要稍后再试。");}
        }finally{c.disconnect();if(active==c)active=null;}
    }
    static JSONObject data(JSONObject root)throws Exception{
        int code=root.optInt("code",-999);if(code!=0)throw new IOException(code==-101?"登录状态已失效，请重新扫码。":"B 站请求失败（"+code+"）："+root.optString("message","请稍后重试。"));
        JSONObject d=root.optJSONObject("data");if(d==null)throw new IOException("B 站返回的数据不完整。");return d;
    }
    Qr qr()throws Exception{
        JSONObject d=data(request("https://passport.bilibili.com/x/passport-login/web/qrcode/generate").json);
        String key=d.getString("qrcode_key"),url=d.getString("url");URL u=checkedUrl(url,false);
        if(!(u.getHost().equals("passport.bilibili.com")||u.getHost().equals("account.bilibili.com"))||key.length()>128)throw new IOException("二维码数据异常。");return new Qr(key,url);
    }
    Poll poll(String key)throws Exception{
        Reply r=request("https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key="+enc(key));JSONObject d=data(r.json);
        int code=d.optInt("code",-1);return new Poll(code,code==0?loginCookies(r.headers,d.optString("url")):"");
    }
    static String loginCookies(Map<String,List<String>> headers,String callback)throws Exception{
        Set<String> names=new HashSet<>(Arrays.asList("SESSDATA","bili_jct","DedeUserID","DedeUserID__ckMd5","sid"));LinkedHashMap<String,String> map=new LinkedHashMap<>();
        for(Map.Entry<String,List<String>> h:headers.entrySet())if(h.getKey()!=null&&h.getKey().equalsIgnoreCase("Set-Cookie"))for(String raw:h.getValue()){
            String s=raw.split(";",2)[0];int eq=s.indexOf('=');if(eq>0&&names.contains(s.substring(0,eq).trim()))map.put(s.substring(0,eq).trim(),s.substring(eq+1));
        }
        if(!map.containsKey("SESSDATA")&&!callback.isEmpty()){
            URL u=new URL(callback);if(!u.getProtocol().equals("https")||u.getUserInfo()!=null||!(u.getHost().equals("passport.bilibili.com")||u.getHost().equals("account.bilibili.com")||u.getHost().equals("www.bilibili.com")||u.getHost().equals("passport.biligame.com")))throw new IOException("登录回调地址异常。");
            String q=u.getQuery();if(q!=null)for(String item:q.split("&")){int eq=item.indexOf('=');if(eq>0&&names.contains(item.substring(0,eq)))map.put(item.substring(0,eq),URLDecoder.decode(item.substring(eq+1),"UTF-8"));}
        }
        if(!map.containsKey("SESSDATA")||map.get("SESSDATA").isEmpty())throw new IOException("扫码已确认，但没有收到完整登录状态，请重试。");
        StringBuilder b=new StringBuilder();for(Map.Entry<String,String> e:map.entrySet()){if(e.getValue().matches(".*[\\r\\n;].*"))throw new IOException("登录数据异常。");if(b.length()>0)b.append("; ");b.append(e.getKey()).append('=').append(e.getValue());}return b.toString();
    }
    JSONObject nav()throws Exception{
        JSONObject r=request("https://api.bilibili.com/x/web-interface/nav").json;
        JSONObject d=r.optJSONObject("data");if(d==null)throw new IOException("无法读取 B 站登录状态。");return d;
    }
    String signed(Map<String,String> p)throws Exception{
        if(!deviceReady){deviceReady=true;try{JSONObject d=data(request("https://api.bilibili.com/x/frontend/finger/spi").json);StringBuilder b=new StringBuilder();for(String k:new String[]{"b_3","b_4"}){String value=d.optString(k,"");if(value.matches("[A-Za-z0-9_.-]{1,256}")){if(b.length()>0)b.append("; ");b.append(k.equals("b_3")?"buvid3":"buvid4").append('=').append(value);}}deviceCookie=b.toString();}catch(IOException e){check();}}
        if(mixin==null){JSONObject w=nav().optJSONObject("wbi_img");if(w==null)throw new IOException("无法取得 B 站签名信息。");StringBuilder b=new StringBuilder();for(String k:new String[]{"img_url","sub_url"}){String s=w.getString(k);s=s.substring(s.lastIndexOf('/')+1);b.append(s.split("\\.",2)[0]);}mixin=mixinKey(b.toString());}
        return signedQuery(p,mixin,System.currentTimeMillis()/1000);
    }
    static Link directLink(String text)throws Exception{
        if(text==null||text.length()>8192)throw new IOException("链接为空或过长。");Link l=new Link();String s=text.trim();
        if(s.matches("BV[0-9A-Za-z]{10}")){l.bvid=s;return l;}if(s.matches("(?i)av[1-9][0-9]{0,15}")){l.aid=Long.parseLong(s.substring(2));return l;}
        Matcher m=Pattern.compile("https?://[^\\s<>\"，。]+",Pattern.CASE_INSENSITIVE).matcher(s);if(!m.find())throw new IOException("请粘贴 B 站视频链接，或输入 BV / av 号。");
        String raw=m.group().replaceAll("[)）\\]}]+$","");URL u=checkedUrl(raw,false);l.url=u.toString();
        if(u.getHost().equalsIgnoreCase("b23.tv"))return l;
        m=Pattern.compile("/video/(BV[0-9A-Za-z]{10}|av[1-9][0-9]{0,15})(?:/|$)",Pattern.CASE_INSENSITIVE).matcher(u.getPath());
        if(!m.find())throw new IOException("第一版支持普通投稿视频链接，暂不支持直播或番剧链接。");
        String id=m.group(1);if(id.startsWith("BV"))l.bvid=id;else if(id.toLowerCase(Locale.ROOT).startsWith("av"))l.aid=Long.parseLong(id.substring(2));else throw new IOException("BV 号大小写不正确。");
        if(u.getQuery()!=null)for(String q:u.getQuery().split("&"))if(q.startsWith("p=")){try{l.page=Integer.parseInt(q.substring(2));}catch(Exception e){throw new IOException("分 P 参数无效。");}if(l.page<1||l.page>10000)throw new IOException("分 P 参数无效。");}
        return l;
    }
    Link resolve(String text)throws Exception{
        Link l=directLink(text);if(l.bvid!=null||l.aid>0)return l;
        URL u=checkedUrl(l.url,false);
        for(int i=0;i<6;i++){
            HttpURLConnection c=open(u,false);try{int status=c.getResponseCode();if(status<300||status>399)throw new IOException("无法展开短链接，请复制完整的视频链接。");String loc=c.getHeaderField("Location");if(loc==null)throw new IOException("短链接没有返回视频地址。");u=checkedUrl(new URL(u,loc).toString(),false);if(!u.getHost().equalsIgnoreCase("b23.tv"))return directLink(u.toString());}finally{c.disconnect();if(active==c)active=null;}
        }throw new IOException("短链接跳转次数过多。");
    }
    Video video(Link link)throws Exception{
        Map<String,String> p=new HashMap<>();if(link.bvid!=null)p.put("bvid",link.bvid);else p.put("aid",Long.toString(link.aid));
        JSONObject d=data(request("https://api.bilibili.com/x/web-interface/wbi/view?"+signed(p)).json);
        Video v=new Video();v.bvid=d.getString("bvid");v.title=d.optString("title","B站视频");v.cover=d.optString("pic","");JSONArray pages=d.optJSONArray("pages");if(pages==null||pages.length()==0)throw new IOException("没有找到可下载的分 P。");
        for(int i=0;i<pages.length();i++){JSONObject x=pages.getJSONObject(i);Part part=new Part();part.cid=x.getLong("cid");part.number=x.optInt("page",i+1);part.title=x.optString("part",v.title);part.seconds=x.optDouble("duration",d.optDouble("duration",0));v.parts.add(part);}return v;
    }
    List<Format> formats(Video v,Part part,int quality)throws Exception{
        referer="https://www.bilibili.com/video/"+v.bvid;
        Map<String,String> p=new HashMap<>();p.put("bvid",v.bvid);p.put("cid",Long.toString(part.cid));p.put("qn",Integer.toString(quality));p.put("fnval","16");p.put("fourk","1");
        JSONObject d=data(request("https://api.bilibili.com/x/player/wbi/playurl?"+signed(p)).json);return parseFormats(d,part.seconds);
    }
    static List<String> streamUrls(JSONObject o)throws Exception{
        List<String> list=new ArrayList<>();String u=o.optString("baseUrl",o.optString("base_url",o.optString("url","")));if(!u.isEmpty())try{list.add(checkedUrl(u,true).toString());}catch(IOException ignored){}
        JSONArray backups=o.optJSONArray("backupUrl");if(backups==null)backups=o.optJSONArray("backup_url");if(backups!=null)for(int i=0;i<backups.length();i++)try{String b=checkedUrl(backups.getString(i),true).toString();if(!list.contains(b))list.add(b);}catch(Exception ignored){}
        return list;
    }
    static List<Format> parseFormats(JSONObject d,double seconds)throws Exception{
        if(d.optInt("is_preview",0)!=0||d.optBoolean("is_preview",false)||d.optInt("drm_tech_type",0)!=0)throw new IOException("这个视频是试看或受保护内容，第一版不处理。");
        Map<Integer,String> names=new HashMap<>();JSONArray support=d.optJSONArray("support_formats");if(support!=null)for(int i=0;i<support.length();i++){JSONObject f=support.getJSONObject(i);names.put(f.optInt("quality"),f.optString("new_description",f.optString("display_desc","")));}
        TreeMap<Integer,Format> formats=new TreeMap<>(Collections.reverseOrder());JSONObject dash=d.optJSONObject("dash");
        if(dash!=null){
            JSONArray audios=dash.optJSONArray("audio"),videos=dash.optJSONArray("video");JSONObject bestAudio=null;
            if(audios!=null)for(int i=0;i<audios.length();i++){JSONObject a=audios.getJSONObject(i);if(a.optString("codecs","").startsWith("mp4a")&&(bestAudio==null||a.optLong("bandwidth")>bestAudio.optLong("bandwidth")))bestAudio=a;}
            if(audios!=null&&audios.length()>0&&bestAudio==null)throw new IOException("没有兼容的 AAC 音轨。");
            if(videos!=null)for(int i=0;i<videos.length();i++){
                JSONObject x=videos.getJSONObject(i);if(!x.optString("codecs","").startsWith("avc")||x.optInt("drm_tech_type",0)!=0)continue;
                Format f=new Format();f.quality=x.optInt("id");if(f.quality==125||f.quality==126)continue;f.width=x.optInt("width");f.height=x.optInt("height");f.label=names.getOrDefault(f.quality,"清晰度 "+f.quality);if(f.label.isEmpty())f.label="清晰度 "+f.quality;
                f.seconds=d.optDouble("timelength",0)>0?d.optDouble("timelength")/1000.0:(dash.optDouble("duration",0)>0?dash.optDouble("duration"):seconds);f.video=streamUrls(x);if(bestAudio!=null)f.audio=streamUrls(bestAudio);
                f.estimate=(long)((x.optLong("bandwidth")+(bestAudio==null?0:bestAudio.optLong("bandwidth")))*f.seconds/8.0);
                if(!f.video.isEmpty()&&(bestAudio==null||!f.audio.isEmpty())&&!formats.containsKey(f.quality))formats.put(f.quality,f);
            }
        }
        if(formats.isEmpty()){
            JSONArray urls=d.optJSONArray("durl");if(urls!=null&&urls.length()==1){Format f=new Format();JSONObject x=urls.getJSONObject(0);f.quality=d.optInt("quality",0);f.label=names.getOrDefault(f.quality,"默认画质");f.video=streamUrls(x);f.seconds=d.optDouble("timelength",seconds*1000)/1000.0;f.estimate=x.optLong("size",0);if(!f.video.isEmpty())formats.put(f.quality,f);}
        }
        if(formats.isEmpty())throw new IOException("没有找到可下载的 H.264 视频。请扫码登录后重新解析，或尝试其他普通投稿视频。");return new ArrayList<>(formats.values());
    }
    interface Progress{void update(String text,int percent);}
    long download(List<String> urls,File file,Progress progress,int begin,int end,String label)throws Exception{
        if(urls.isEmpty())throw new IOException("没有可用的视频地址。");Exception last=null;
        for(String url:urls){
            check();HttpURLConnection c=null;try{
                c=response(checkedUrl(url,true),true);long size=c.getContentLengthLong();if(size>MAX_BYTES)throw new IOException("单个视频流超过 8 GB，第一版暂不处理。");
                if(size>0&&file.getParentFile().getUsableSpace()<size*2+64L*1024*1024)throw new IOException("手机内部空间不足，下载和合并需要额外空间。");
                long total=0,lastUi=0;try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(file)){
                    byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){check();total+=n;if(total>MAX_BYTES)throw new IOException("视频流超过 8 GB。");if(file.getParentFile().getUsableSpace()<64L*1024*1024)throw new IOException("手机内部空间不足。");out.write(b,0,n);
                        long now=System.currentTimeMillis();if(now-lastUi>300){lastUi=now;int percent=size>0?begin+(int)Math.min(end-begin,total*(end-begin)/size):begin;progress.update(label+String.format(Locale.CHINA," %.1f MB",total/1048576.0),percent);}
                    }
                }
                if(total<128||(size>=0&&total!=size))throw new IOException("下载未完成，请检查网络后重试。");return total;
            }catch(Exception e){check();last=e;file.delete();}finally{if(c!=null){c.disconnect();if(active==c)active=null;}}
        }throw last==null?new IOException("下载失败。"):last;
    }
}
