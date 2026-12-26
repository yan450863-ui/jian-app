package cn.jianapp;
import org.json.*;import java.io.IOException;import java.util.*;
final class ModuleUpdateFeed {
 static final String URL="https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/modules.json";
 static final class Release {final String id,title,version,url,sha256;final long versionCode,minHost,size;Release(String i,String t,String v,String u,String h,long c,long m,long s){id=i;title=t;version=v;url=u;sha256=h;versionCode=c;minHost=m;size=s;}}
 final Map<String,Release> releases;private ModuleUpdateFeed(Map<String,Release> r){releases=r;}
 static ModuleUpdateFeed parse(String json)throws IOException{try{JSONObject root=new JSONObject(json);if(root.getInt("schema")!=1)throw invalid();JSONArray a=root.getJSONArray("modules");if(a.length()>64)throw invalid();Map<String,Release> out=new LinkedHashMap<>();for(int i=0;i<a.length();i++){JSONObject m=a.getJSONObject(i);String id=m.getString("id"),title=m.getString("title"),v=m.getString("version"),url=m.getString("url"),hash=m.getString("sha256").toLowerCase(Locale.ROOT);long size=m.getLong("size"),code=m.getLong("versionCode"),host=m.getLong("minHost");if(!ModuleDataStore.known(id)||!v.matches("[0-9]+\\.[0-9]+\\.[0-9]+")||title.trim().isEmpty()||title.length()>40||!url.startsWith("https://")||url.length()>500||!hash.matches("[a-f0-9]{64}")||size<1||size>ModuleDataStore.MAX_ARCHIVE||code<1||host<1||out.containsKey(id))throw invalid();out.put(id,new Release(id,title,v,url,hash,code,host,size));}return new ModuleUpdateFeed(out);}catch(JSONException|IllegalArgumentException e){throw new IOException("模块更新清单无效。",e);}}
 private static IOException invalid(){return new IOException("模块更新清单无效。");}
}
