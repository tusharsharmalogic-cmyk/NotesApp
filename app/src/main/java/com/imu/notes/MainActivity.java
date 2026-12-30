package com.imu.notes;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import java.io.*;
import java.net.*;

public class MainActivity extends Activity {
    static final String URL_ = "http://127.0.0.1:5001/";
    WebView web;
    ValueCallback<Uri[]> picker;
    boolean loaded, waiting;

    // Server idle hokar band ho gaya ho to request se pehle use jagata hai
    static final String HOOK = "(()=>{if(window.__h)return;__h=1;const f=window.fetch;"
        + "const up=async()=>{App.wake();for(let i=0;i<40;i++){await new Promise(r=>setTimeout(r,500));"
        + "try{if((await f('/ping')).ok)return}catch(e){}}};"
        + "window.fetch=async(...a)=>{try{return await f(...a)}catch(e){await up();return f(...a)}};"
        + "document.addEventListener('error',async e=>{const t=e.target;if(t.tagName==='IMG'&&!t.dataset.r){"
        + "t.dataset.r=1;await up();t.src=t.src}},true)})()";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setSupportZoom(true);
        web.getSettings().setBuiltInZoomControls(true);   // pinch zoom
        web.getSettings().setDisplayZoomControls(false);  // +/- buttons nahi
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface public void wake() { runOnUiThread(() -> start()); }
        }, "App");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String u) {
                if (u.startsWith(URL_)) v.evaluateJavascript(HOOK, null);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if ("127.0.0.1".equals(r.getUrl().getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                Intent i = p.createIntent();
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, 1);
                return true;
            }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip").putExtra(Intent.EXTRA_TITLE, "notes-backup.zip");
            startActivityForResult(i, 2);
        });
        if (checkSelfPermission(Termux.PERM) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Termux.PERM}, 1);
        else connect();
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) connect();
        else help("Permission nahi mili. Settings > Apps > Notes > Permissions > Additional > Run commands in Termux ko Allow karo.");
    }

    @Override protected void onResume() {
        super.onResume();
        if (loaded) start();
    }

    boolean start() {
        try { Termux.run(this); return true; }
        catch (Exception e) { help("Termux start nahi hua: " + e.getMessage()); return false; }
    }

    void help(String msg) {
        new AlertDialog.Builder(this).setMessage(msg)
            .setPositiveButton("Retry", (d, w) -> connect())
            .setNeutralButton("Termux kholo", (d, w) -> {
                Intent i = getPackageManager().getLaunchIntentForPackage("com.termux");
                if (i != null) startActivity(i);
            }).show();
    }

    void connect() {
        if (waiting || !start()) return;
        waiting = true;
        web.loadData("<h3>Server chalu ho raha hai... (pehli baar kuch minute lag sakte hain)</h3>", "text/html", "utf-8");
        String want = Termux.version(this);
        new Thread(() -> {
            boolean ok = false;
            for (int n = 0; n < 300 && !ok && !isDestroyed(); n++) {
                try {
                    HttpURLConnection h = (HttpURLConnection) new URL(URL_ + "ping").openConnection();
                    h.setConnectTimeout(1000);
                    h.setReadTimeout(1000);
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream()))) {
                        ok = want.equals(r.readLine());
                    }
                } catch (IOException ignored) { }
                if (!ok) SystemClock.sleep(1000);
            }
            boolean up = ok;
            runOnUiThread(() -> {
                waiting = false;
                if (isDestroyed()) return;
                if (up) { loaded = true; web.loadUrl(URL_); }
                else help("Server nahi chala. Check karo: allow-external-apps=true, aur ~/notesapp/log");
            });
        }).start();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 1 && picker != null) {
            Uri[] u = WebChromeClient.FileChooserParams.parseResult(res, data);
            if (res == RESULT_OK && data != null && data.getClipData() != null) {
                u = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < u.length; i++) u[i] = data.getClipData().getItemAt(i).getUri();
            }
            picker.onReceiveValue(u);
            picker = null;
        } else if (req == 2 && res == RESULT_OK && data != null) {
            start();
            Uri to = data.getData();
            new Thread(() -> {
                String m = "Backup save nahi hua, dobara try karo";
                for (int n = 0; n < 10; n++) {
                    try (InputStream in = new URL(URL_ + "api/export").openStream();
                         OutputStream out = getContentResolver().openOutputStream(to)) {
                        byte[] b = new byte[8192];
                        for (int k; (k = in.read(b)) > 0; ) out.write(b, 0, k);
                        m = "Backup save ho gaya";
                        break;
                    } catch (IOException e) { SystemClock.sleep(1000); }
                }
                String msg = m;
                runOnUiThread(() -> android.widget.Toast.makeText(this, msg, 1).show());
            }).start();
        }
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
