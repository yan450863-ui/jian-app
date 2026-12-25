// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.json.JSONObject;

/** One-way localStorage copy. Both pages contain only a fixed, empty host document. */
final class MiniLegacyStorage {
    // Leave room in the Binder transaction for the provider response and other calls.
    private static final int LIMIT = 256 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private MiniLegacyStorage() { }

    // Runs on the host provider's Binder thread, after checking the installed legacy ID.
    static byte[] read(Context context, String id) throws IOException {
        if (Looper.myLooper() == Looper.getMainLooper() || !PersonalModule.validId(id)) throw new IOException();
        String origin = "https://mini-" + id.replace('.', '-') + ".jian.local";
        CompletableFuture<String> result = new CompletableFuture<>();
        MAIN.post(() -> evaluate(context, origin, """
                const pairs=[];
                let length=0;
                for (let i=0; i<localStorage.length; ++i) {
                  const k=localStorage.key(i), v=localStorage.getItem(k);
                  length+=k.length+v.length+6;
                  if (length>262144) return false;
                  pairs.push([k,v]);
                }
                return pairs;
                """, result::complete));
        try {
            String json = result.get(9, TimeUnit.SECONDS);
            if ("false".equals(json)) throw tooLarge();
            if (json == null || !json.startsWith("[")) throw new IOException();
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > LIMIT) throw tooLarge();
            return bytes;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            throw new IOException(failure);
        }
    }

    private static MiniPackage.Failure tooLarge() {
        return new MiniPackage.Failure("limit_exceeded", "旧数据超过 256 KiB，未导入。原件仍保留。");
    }

    static void isEmpty(Context context, String origin, Consumer<String> result) {
        evaluate(context, origin, "return localStorage.length===0;", result);
    }

    static void importIntoEmpty(Context context, String origin, byte[] snapshot, Consumer<String> result) {
        if (snapshot == null || snapshot.length > LIMIT) { result.accept(null); return; }
        // Quote the entire payload as data. A stored string is never executable source.
        String json = JSONObject.quote(new String(snapshot, StandardCharsets.UTF_8))
                .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        evaluate(context, origin, "const items=JSON.parse(" + json + ");" + """
                if (localStorage.length!==0) return false;
                const added=[];
                try {
                  for (const [key,value] of items) {
                    if (localStorage.getItem(key)!==null) throw Error();
                    localStorage.setItem(key,value);
                    added.push([key,value]);
                  }
                  return true;
                } catch(e) {
                  for (const [key,value] of added) {
                    if (localStorage.getItem(key)===value) localStorage.removeItem(key);
                  }
                  return null;
                }
                """, result);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void evaluate(Context context, String origin, String body, Consumer<String> result) {
        final WebView page;
        try { page = new WebView(context.getApplicationContext()); }
        catch (RuntimeException unavailable) { result.accept(null); return; }
        class Blank extends WebViewClient implements Runnable {
            boolean evaluating, finished;
            @Override public void run() { finish(null); }
            void finish(String value) {
                if (finished) return;
                finished = true;
                MAIN.removeCallbacks(this);
                MAIN.post(() -> { page.destroy(); result.accept(value); });
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (finished || evaluating) return;
                evaluating = true;
                try {
                    page.evaluateJavascript("(()=>{if(location.origin!==" + JSONObject.quote(origin)
                            + ")return null;" + body + "})()", this::finish);
                } catch (RuntimeException unavailable) { finish(null); }
            }
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail detail) {
                finish(null);
                return true;
            }
        }
        Blank client = new Blank();
        try {
            WebSettings settings = page.getSettings();
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setBlockNetworkLoads(true);
            settings.setDomStorageEnabled(true);
            settings.setJavaScriptEnabled(true);
            page.setWebViewClient(client);
            // A previous runner may have paused timers across this process. Do not change host timers.
            if (android.os.Build.VERSION.SDK_INT >= 28 && android.app.Application.getProcessName().endsWith(":mini_web"))
                page.resumeTimers();
            MAIN.postDelayed(client, 8000);
            page.loadDataWithBaseURL(origin + "/", "<!doctype html><meta charset=utf-8>", "text/html", "UTF-8", null);
        } catch (RuntimeException unavailable) { client.finish(null); }
    }
}
