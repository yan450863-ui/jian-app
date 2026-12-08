package com.simpleplayer.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test APK only. Durable, narrowly scoped snapshots; never touches other app features. */
public final class PlayerTestFixture implements AutoCloseable {
    private static final String ROOT="player-regression-snapshots";
    private static final String[] PREFS={"playback","video_playback","music_playback","simple_player_recent"};
    private final Context context;
    private final File snapshot;
    private final boolean backupDirectoryExisted;
    private boolean closed;
    private long copied;
    public PlayerTestFixture(Context context) throws Exception {
        this.context=context.getApplicationContext();
        java.lang.reflect.Field gateField=cn.jianapp.ModuleRuntime.class.getDeclaredField("lifecycle");gateField.setAccessible(true);
        if(((cn.jianapp.ModuleLifecycleGate)gateField.get(null)).isInUse("player"))throw new IOException("Close existing player pages and services before snapshot");
        File root=new File(context.getFilesDir(),ROOT);
        File[] pending=root.listFiles();
        if(pending!=null && pending.length>0) throw new IOException("Previous player test snapshot exists; run restoreSnapshot before new tests");
        File backup=new File(context.getFilesDir(),"player-backup");
        for(String suffix:new String[]{"",".bak",".new"}) if(new File(backup,"transaction.json"+suffix).exists())
            throw new IOException("User import transaction is pending; do not run regression");
        backupDirectoryExisted=backup.exists();
        snapshot=new File(root,UUID.randomUUID().toString());
        if(!snapshot.mkdirs())throw new IOException("Cannot create durable test snapshot");
        try {
            JSONObject manifest=new JSONObject().put("schema",1).put("backupDirectoryExisted",backupDirectoryExisted);
            JSONObject prefs=new JSONObject();
            for(String name:PREFS) prefs.put(name,preferences(context.getSharedPreferences(name,0).getAll()));
            manifest.put("preferences",prefs);
            JSONArray files=new JSONArray();
            synchronized(MusicCatalog.class) {
                File[] top=context.getFilesDir().listFiles();
                if(top!=null)for(File file:top)if(isTopFile(file.getName()))capture(file,files);
                if(backup.exists())captureTree(backup,files);
            }
            manifest.put("files",files);
            Files.write(new File(snapshot,"manifest.json").toPath(),manifest.toString().getBytes(StandardCharsets.UTF_8));
            new File(snapshot,"scratch").mkdir();
        } catch(Exception failure) { eraseWithin(snapshot,snapshot);throw failure; }
    }
    public File directory(){return new File(snapshot,"scratch");}
    public String id(){return snapshot.getName();}
    private void captureTree(File folder,JSONArray rows)throws Exception {
        if(Files.isSymbolicLink(folder.toPath()))throw new IOException("Symlink in player snapshot input");
        File[] files=folder.listFiles();if(files==null)throw new IOException("Cannot read player backup directory");
        for(File file:files)if(file.isDirectory())captureTree(file,rows);else capture(file,rows);
    }
    private void capture(File file,JSONArray rows)throws Exception {
        if(Files.isSymbolicLink(file.toPath()) || !file.isFile())throw new IOException("Invalid player snapshot file");
        copied+=file.length();if(copied>128L*1024*1024)throw new IOException("Player snapshot exceeds 128 MiB");
        String path=context.getFilesDir().toPath().relativize(file.toPath()).toString().replace('\\','/');
        File copy=new File(snapshot,"files/"+path);copy.getParentFile().mkdirs();
        Files.copy(file.toPath(),copy.toPath());rows.put(path);
    }
    private static JSONObject preferences(Map<String,?> values)throws Exception {
        JSONObject object=new JSONObject();
        for(Map.Entry<String,?> entry:values.entrySet()) {
            Object value=entry.getValue();String type;
            if(value instanceof Boolean)type="boolean";else if(value instanceof Integer)type="int";
            else if(value instanceof Long)type="long";else if(value instanceof Float)type="float";
            else if(value instanceof Set)type="set";else if(value instanceof String)type="string";
            else throw new IOException("Unknown preference type");
            object.put(entry.getKey(),new JSONObject().put("type",type).put("value",value instanceof Set?new JSONArray((Set<?>)value):value));
        }
        return object;
    }
    private static void restorePrefs(Context context,JSONObject prefs)throws Exception {
        for(String name:PREFS) {
            JSONObject values=prefs.getJSONObject(name);
            SharedPreferences.Editor edit=context.getSharedPreferences(name,0).edit().clear();
            java.util.Iterator<String> keys=values.keys();
            while(keys.hasNext()) {
                String key=keys.next();JSONObject row=values.getJSONObject(key);
                switch(row.getString("type")) {
                    case "boolean":edit.putBoolean(key,row.getBoolean("value"));break;
                    case "int":edit.putInt(key,row.getInt("value"));break;
                    case "long":edit.putLong(key,row.getLong("value"));break;
                    case "float":edit.putFloat(key,(float)row.getDouble("value"));break;
                    case "string":edit.putString(key,row.getString("value"));break;
                    case "set":Set<String> set=new HashSet<>();JSONArray a=row.getJSONArray("value");for(int i=0;i<a.length();i++)set.add(a.getString(i));edit.putStringSet(key,set);break;
                    default:throw new IOException("Unknown saved preference type");
                }
            }
            if(!edit.commit())throw new IOException("Failed to restore player preferences");
        }
    }
    private static void validatePrefs(JSONObject prefs)throws Exception {
        for(String name:PREFS){JSONObject values=prefs.getJSONObject(name);java.util.Iterator<String> keys=values.keys();
            while(keys.hasNext()){JSONObject row=values.getJSONObject(keys.next());switch(row.getString("type")){
                case "boolean":row.getBoolean("value");break;case "int":row.getInt("value");break;case "long":row.getLong("value");break;
                case "float":double n=row.getDouble("value");if(!Double.isFinite(n))throw new IOException("Invalid saved float");break;
                case "string":row.getString("value");break;case "set":JSONArray a=row.getJSONArray("value");for(int i=0;i<a.length();i++)a.getString(i);break;
                default:throw new IOException("Unknown saved preference type");
            }}
        }
    }
    private static boolean isTopFile(String name) {
        return name.matches("music_library\\.json(?:\\.bak|\\.new)?") || name.matches("lyrics-[0-9a-f]{32}\\.json(?:\\.bak|\\.new)?");
    }
    private static boolean allowed(String path) { return isTopFile(path)||path.startsWith("player-backup/"); }
    public static void restore(Context context,String id)throws Exception {
        java.lang.reflect.Field gateField=cn.jianapp.ModuleRuntime.class.getDeclaredField("lifecycle");gateField.setAccessible(true);
        if(((cn.jianapp.ModuleLifecycleGate)gateField.get(null)).isInUse("player"))throw new IOException("Close player pages/services before restoring test snapshot");
        if(id==null || !id.matches("[0-9a-f-]{36}"))throw new IOException("Invalid snapshot id");
        File root=new File(context.getFilesDir(),ROOT), snapshot=new File(root,id);
        File manifestFile=new File(snapshot,"manifest.json");
        if(!manifestFile.isFile() || manifestFile.length()>2*1024*1024)throw new IOException("Missing snapshot manifest");
        JSONObject manifest=new JSONObject(new String(Files.readAllBytes(manifestFile.toPath()),StandardCharsets.UTF_8));
        if(manifest.getInt("schema")!=1)throw new IOException("Unsupported snapshot");
        validatePrefs(manifest.getJSONObject("preferences"));
        manifest.getBoolean("backupDirectoryExisted");
        JSONArray files=manifest.getJSONArray("files");
        for(int i=0;i<files.length();i++) {
            String relative=files.getString(i);
            if(!allowed(relative) || relative.contains("..") || relative.contains("\\"))throw new IOException("Invalid snapshot path");
            File source=new File(snapshot,"files/"+relative);
            if(!source.isFile() || !source.getCanonicalPath().startsWith(snapshot.getCanonicalPath()+File.separator))throw new IOException("Incomplete snapshot");
        }
        File stage=new File(snapshot,"restore-stage");
        if(stage.exists())eraseWithin(stage,stage);
        for(int i=0;i<files.length();i++){String relative=files.getString(i);File copy=new File(stage,relative);copy.getParentFile().mkdirs();Files.copy(new File(snapshot,"files/"+relative).toPath(),copy.toPath());}
        synchronized(MusicCatalog.class) {
            File[] top=context.getFilesDir().listFiles();
            if(top!=null)for(File file:top)if(isTopFile(file.getName()))Files.deleteIfExists(file.toPath());
            File backup=new File(context.getFilesDir(),"player-backup");
            if(backup.exists())eraseWithin(backup,backup);
            for(int i=0;i<files.length();i++) {
                String relative=files.getString(i);File target=new File(context.getFilesDir(),relative);
                target.getParentFile().mkdirs();Files.move(new File(stage,relative).toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            if(manifest.getBoolean("backupDirectoryExisted"))backup.mkdirs();
            restorePrefs(context,manifest.getJSONObject("preferences"));
        }
        eraseWithin(snapshot,snapshot);
    }
    private static void eraseWithin(File root,File file)throws IOException {
        String base=root.getCanonicalPath(),target=file.getCanonicalPath();
        if(!target.equals(base) && !target.startsWith(base+File.separator))throw new IOException("Cleanup escaped test-owned directory");
        if(Files.isSymbolicLink(file.toPath()))throw new IOException("Symlink in cleanup");
        if(file.isDirectory()){File[] children=file.listFiles();if(children==null)throw new IOException("Cannot enumerate cleanup");for(File child:children)eraseWithin(root,child);}
        Files.deleteIfExists(file.toPath());
    }
    @Override public void close()throws Exception { if(!closed){restore(context,snapshot.getName());closed=true;} }
}
