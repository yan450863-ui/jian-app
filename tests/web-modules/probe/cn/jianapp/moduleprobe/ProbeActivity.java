package cn.jianapp.moduleprobe;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.ResultReceiver;
import android.widget.TextView;

/** Synthetic caller only, never shipped; uses the actual signed SugarDot package identity. */
public final class ProbeActivity extends Activity {
    private boolean sent;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this); text.setText("模块联通测试夹具"); setContentView(text);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || sent) return;
        sent = true;
        Bundle reply;
        try {
            if (getPackageManager().checkSignatures(getPackageName(), "cn.jianapp.offline") != PackageManager.SIGNATURE_MATCH)
                throw new SecurityException();
            String method = getIntent().getStringExtra("method");
            Bundle args = getIntent().hasExtra("expected") ? new Bundle() : null;
            if (args != null) args.putInt("expectedVersion", getIntent().getIntExtra("expected", -1));
            reply = getContentResolver().call(Uri.parse("content://cn.jianapp.offline.webmodules"), method,
                    getIntent().getStringExtra("arg"), args);
            if (getIntent().getBooleanExtra("launch", false) && reply != null && "ok".equals(reply.getString("code"))) {
                PendingIntent launch = reply.getParcelable("launch");
                if (launch == null || !"cn.jianapp.offline".equals(launch.getCreatorPackage())) throw new SecurityException();
                Bundle options = Build.VERSION.SDK_INT >= 34 ? ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() : null;
                launch.send(this, 0, null, null, null, null, options);
            }
            if (reply == null) reply = new Bundle();
            reply.putInt("callerUid", android.os.Process.myUid());
        } catch (Exception error) { reply = new Bundle(); reply.putString("code", error.getClass().getSimpleName()); }
        ResultReceiver callback = getIntent().getParcelableExtra("callback");
        if (callback != null) callback.send(1, reply);
        finish();
    }
}
