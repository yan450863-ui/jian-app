package com.simpleplayer.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Video and music have independent settings, with a one-time migration from old releases. */
final class PlaybackSettings {
    static SharedPreferences forMode(Context context, boolean music) {
        SharedPreferences target=context.getSharedPreferences(music?"music_playback":"video_playback",Context.MODE_PRIVATE);
        if(!target.getBoolean("migrated",false)) {
            org.json.JSONObject defaults=new org.json.JSONObject();
            try(java.io.InputStream in=cn.jianapp.ModuleDataStore.asset(context,"player","player.json")) {
                byte[] bytes=new byte[2048];int n=in.read(bytes);if(n>0)defaults=new org.json.JSONObject(new String(bytes,0,n,java.nio.charset.StandardCharsets.UTF_8));
            }catch(Exception ignored){} // Older signed player packs retain built-in defaults.
            SharedPreferences legacy=context.getSharedPreferences("playback",Context.MODE_PRIVATE);
            SharedPreferences.Editor edit=target.edit()
                    .putBoolean("backgroundPlay",music)
                    .putFloat("normalSpeed",legacy.getFloat("normalSpeed",1f))
                    .putBoolean("migrated",true);
            if(!music) edit.putFloat("holdSpeed",legacy.getFloat("holdSpeed",(float)defaults.optDouble("holdSpeed",2)))
                    .putInt("jumpSeconds",legacy.getInt("jumpSeconds",defaults.optInt("jumpSeconds",10)))
                    .putInt("aspectMode",1);
            edit.apply();
        }
        if(!music && !target.getBoolean("fitDefaultApplied",false)) {
            SharedPreferences.Editor update=target.edit().putBoolean("fitDefaultApplied",true);
            if(target.getInt("aspectMode",0)==0) update.putInt("aspectMode",1);
            update.apply();
        }
        return target;
    }
}
