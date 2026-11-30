package cn.jianapp;

import android.content.*;
import android.os.*;
import java.io.File;

/** Binds to the isolated native conversion process. All callbacks are on the main thread. */
public final class ConverterClient implements AutoCloseable {
    public interface Listener {
        void onProgress(String message);
        void onSuccess(File output);
        void onError(String message);
    }
    private final Context context;
    private Listener listener;
    private File input, output;
    private boolean bound, finished;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Messenger replies = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        if (listener == null || finished) return true;
        String detail = message.getData().getString("message", "");
        if (message.what == 2) listener.onProgress(detail);
        else if (message.what == 3) { finished = true; listener.onSuccess(output); }
        else if (message.what == 4) fail(detail);
        return true;
    }));
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (listener == null) return;
            Message message = Message.obtain(null, 1);
            Bundle data = new Bundle();
            data.putString("input", input.getAbsolutePath());
            data.putString("output", output.getAbsolutePath());
            message.setData(data);
            message.replyTo = replies;
            try { new Messenger(binder).send(message); }
            catch (RemoteException e) { fail("转换服务连接失败，请重试。"); }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (!finished) fail("转换引擎意外停止。文档可能损坏、受密码保护，或手机内存不足。");
        }
        @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }
        @Override public void onNullBinding(ComponentName name) { fail("转换服务不可用，请重试。"); }
    };
    public ConverterClient(Context context) { this.context = context.getApplicationContext(); }
    public void convert(File input, File output, Listener listener) {
        close();
        this.input = input; this.output = output; this.listener = listener; this.finished = false;
        try {
            Intent intent = new Intent(context, ConversionService.class);
            context.startForegroundService(intent);
            bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!bound) { context.stopService(intent); fail("无法启动转换服务。"); }
        } catch (RuntimeException e) { fail("无法启动转换，请返回应用前台后重试。"); }
    }
    private void fail(String message) {
        if (finished) return;
        finished = true;
        if (listener != null) listener.onError(message);
    }
    @Override public void close() {
        listener = null;
        if (bound) {
            try { context.unbindService(connection); } catch (IllegalArgumentException ignored) { }
            bound = false;
        }
    }
}
