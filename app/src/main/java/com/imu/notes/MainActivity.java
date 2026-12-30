package com.imu.notes;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.Toast;
import android.webkit.*;
import java.io.*;

public class MainActivity extends Activity {
    static final String URL_ = "http://127.0.0.1:5077/";
    static Server server;
    WebView web;
    ValueCallback<Uri[]> picker;
    boolean loaded, asking;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setSupportZoom(true);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.setWebViewClient(new WebViewClient() {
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
        if (Build.VERSION.SDK_INT < 30 && !allowed())
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
    }

    boolean allowed() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onResume() {
        super.onResume();
        if (loaded) return;
        if (allowed()) open();
        else if (Build.VERSION.SDK_INT >= 30 && !asking) {
            asking = true;
            new AlertDialog.Builder(this)
                .setMessage("/sdcard/NOTES padhne ke liye \"All files access\" allow karo.")
                .setCancelable(false)
                .setPositiveButton("Settings kholo", (d, w) -> {
                    asking = false;
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                }).show();
        }
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        if (allowed()) open();
        else Toast.makeText(this, "Storage permission ke bina notes nahi khulenge", Toast.LENGTH_LONG).show();
    }

    static String token;

    void open() {
        try {
            if (server == null) {
                token = java.util.UUID.randomUUID().toString();
                android.content.res.AssetManager a = getApplicationContext().getAssets();
                Server s = new Server(new File(Environment.getExternalStorageDirectory(), "NOTES"),
                        getCacheDir(), a::open, token);
                s.start(5077);
                server = s;
            }
            CookieManager.getInstance().setCookie(URL_, "t=" + token);
            web.loadUrl(URL_);
            loaded = true;
        } catch (IOException e) {
            Toast.makeText(this, "Server start nahi hua: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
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
            Uri to = data.getData();
            new Thread(() -> {
                String m = "Backup save ho gaya";
                try (OutputStream out = getContentResolver().openOutputStream(to)) { server.export(out); }
                catch (Exception e) { m = "Backup save nahi hua, dobara try karo"; }
                String msg = m;
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }).start();
        }
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
