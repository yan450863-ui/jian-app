package cn.jianapp;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;

/** Keeps native crashes away from the screen and bounds the lifetime of a stuck document. */
public final class ConversionService extends Service {
    private static final String CHANNEL = "conversion";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Messenger client;
    private boolean busy;
    private File temporaryOutput;
    private final Runnable timeout = () -> {
        if (!busy) return;
        send(4, "文档转换超过 3 分钟，已停止。请尝试较小的文档。");
        if (temporaryOutput != null) temporaryOutput.delete();
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
        main.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 250);
    };
    private final Messenger incoming = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        if (message.what != 1) return true;
        if (busy) {
            reply(message.replyTo, 4, "上一份文档仍在转换，请稍后重试。");
            return true;
        }
        client = message.replyTo;
        String inputPath = message.getData().getString("input");
        String outputPath = message.getData().getString("output");
        busy = true;
        main.removeCallbacks(this.idleStop);
        main.postDelayed(timeout, 180_000);
        worker.execute(() -> convert(inputPath, outputPath));
        return true;
    }));
    private final Runnable idleStop = () -> { if (!busy) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "文档转换", NotificationManager.IMPORTANCE_LOW));
        promote("正在准备离线转换");
    }
    private void promote(String detail) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(cn.jianapp.common.R.drawable.ic_mark).setContentTitle("简应用 · Word 转 PDF")
                .setContentText(detail).setOngoing(true).setContentIntent(pending).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, notification);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        promote(busy ? "正在转换文档" : "正在准备离线转换");
        main.removeCallbacks(idleStop); main.postDelayed(idleStop, 15000);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return incoming.getBinder(); }
    private void convert(String inputPath, String outputPath) {
        File temporary = null;
        try {
            ModuleRuntime.pdfBusy(this,true);
            if (inputPath == null || outputPath == null) throw new IOException("未选择文档。");
            File input = new File(inputPath).getCanonicalFile();
            File output = new File(outputPath).getCanonicalFile();
            File inputRoot = new File(getFilesDir(), "documents").getCanonicalFile();
            File outputRoot = new File(getFilesDir(), "results").getCanonicalFile();
            if (!input.getPath().startsWith(inputRoot.getPath() + File.separator)
                    || !output.getPath().startsWith(outputRoot.getPath() + File.separator)
                    || !output.getName().endsWith(".pdf")) throw new IOException("文档路径无效。");
            if (!input.isFile() || input.length() == 0 || input.length() > 100L * 1024 * 1024) throw new IOException("请选择 100 MB 以内的非空 Word 文档。");
            outputRoot.mkdirs();
            if (output.exists()) throw new IOException("目标文件已存在，请重新选择转换。");
            temporary = new File(outputRoot, output.getName() + ".part.pdf");
            temporaryOutput = temporary;
            OfflineConverter.convert(this, input, temporary, status -> main.post(() -> {
                send(2, status); promote(status);
            }));
            try (FileInputStream stream = new FileInputStream(temporary)) {
                byte[] signature = new byte[5];
                if (stream.read(signature) != 5 || !new String(signature, java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-")) throw new IOException("转换未生成有效的 PDF。");
            }
            if (!temporary.renameTo(output)) throw new IOException("无法保存转换结果，请检查剩余空间。");
            main.post(() -> finish(3, "转换完成"));
        } catch (Throwable e) {
            if (temporary != null) temporary.delete();
            String detail = e.getMessage();
            final String reason = detail == null || detail.isBlank() ? "无法转换该文档，请检查文件是否损坏或受密码保护。" : detail;
            main.post(() -> finish(4, reason));
        } finally {try {ModuleRuntime.pdfBusy(this,false);} catch (IOException ignored) {}}
    }
    private void finish(int result, String message) {
        main.removeCallbacks(timeout);
        send(result, message); busy = false; temporaryOutput = null;
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
    }
    private void send(int what, String text) { reply(client, what, text); }
    private static void reply(Messenger target, int what, String text) {
        if (target == null) return;
        Message message = Message.obtain(null, what);
        Bundle bundle = new Bundle(); bundle.putString("message", text); message.setData(bundle);
        try { target.send(message); } catch (RemoteException ignored) { }
    }
    @Override public void onTimeout(int startId, int fgsType) { timeout.run(); }
    @Override public void onDestroy() { main.removeCallbacks(idleStop); super.onDestroy(); if (!busy) worker.shutdown(); }
}
