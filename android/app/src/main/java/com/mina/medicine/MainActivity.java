package com.mina.medicine;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private Uri cameraUri;
    private WebView printWeb;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.addJavascriptInterface(new M3Update(this, web, "medicine"), "M3U");
        web.addJavascriptInterface(new M3Feedback(this, web), "M3");
        web.addJavascriptInterface(new MKNative(this, web), "MKN");
        web.addJavascriptInterface(new MKLang(this), "MKL");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                cameraUri = null;
                boolean image = false;
                try {
                    for (String a : p.getAcceptTypes()) if (a != null && a.startsWith("image")) image = true;
                } catch (Exception ignored) { }
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(image ? "image/*" : "*/*");
                Intent chooser = Intent.createChooser(i, image ? MKLang.L(MainActivity.this, "Add a photo", "إضافة صورة") : MKLang.L(MainActivity.this, "Choose file", "اختار ملف"));
                // photos: offer the camera too (the picture is saved in Pictures/Medicine)
                if (image && Build.VERSION.SDK_INT >= 29) {
                    try {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Images.Media.DISPLAY_NAME, "medicine-" + System.currentTimeMillis() + ".jpg");
                        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                        cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Medicine");
                        cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                        Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        cam.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                        cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        if (cameraUri != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cam});
                    } catch (Exception e) {
                        cameraUri = null;
                    }
                }
                try {
                    startActivityForResult(chooser, PICK);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.onAppResume&&window.onAppResume()", null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || fileCallback == null) return;
        Uri[] out = null;
        if (res == RESULT_OK && data != null && data.getData() != null && !data.getData().equals(cameraUri)) {
            out = new Uri[]{ data.getData() };
            if (cameraUri != null) try { getContentResolver().delete(cameraUri, null, null); } catch (Exception ignored) { }
        }
        else if (res == RESULT_OK && cameraUri != null) out = new Uri[]{ cameraUri };
        else if (cameraUri != null) {
            try { getContentResolver().delete(cameraUri, null, null); } catch (Exception ignored) { }
        }
        cameraUri = null;
        fileCallback.onReceiveValue(out);
        fileCallback = null;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        // 1) let the page close its top popup / menu, 2) go back in the page history,
        // 3) go to the first tab, 4) only then send the app to the background (never kill it).
        web.evaluateJavascript("(function(){try{return !!(window.MK&&MK.back())}catch(e){return false}})()", v -> {
            if ("true".equals(v)) return;
            if (web.canGoBack()) { web.goBack(); return; }
            web.evaluateJavascript("(function(){try{return !!(window.MK&&MK.home())}catch(e){return false}})()", h -> {
                if (!"true".equals(h)) moveTaskToBack(true);
            });
        });
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (web != null) web.evaluateJavascript("window.onDeviceTheme&&window.onDeviceTheme()", null);
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) { }
    }

    /** Functions the page can call as Android.xxx(). */
    private class Bridge {
        /** Paints the navigation bar like the bottom of the page (a bottom sheet, the page, a dim popup). */
        @JavascriptInterface
        public void setNav(final String color, final boolean darkIcons) {
            runOnUiThread(() -> {
                try {
                    android.view.Window w = getWindow();
                    w.setNavigationBarColor(android.graphics.Color.parseColor(color));
                    if (Build.VERSION.SDK_INT >= 26) {
                        android.view.View d = w.getDecorView();
                        int f = d.getSystemUiVisibility();
                        f = darkIcons ? (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                        d.setSystemUiVisibility(f);
                    }
                } catch (Exception ignored) {}
            });
        }

        /** Paints the phone's status and navigation bars like the page and picks light or dark icons. */
        @JavascriptInterface
        public void setBars(final String color, final boolean darkIcons) {
            runOnUiThread(() -> {
                try {
                    android.view.Window w = getWindow();
                    int c = android.graphics.Color.parseColor(color);
                    w.setStatusBarColor(c);
                    w.setNavigationBarColor(c);
                    android.view.View d = w.getDecorView();
                    int f = d.getSystemUiVisibility();
                    f = darkIcons ? (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                    if (Build.VERSION.SDK_INT >= 26) {
                        f = darkIcons ? (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                    }
                    d.setSystemUiVisibility(f);
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public boolean isDark() {
            int m = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return m == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }

        @JavascriptInterface
        public String saveFile(String name, String text) {
            try {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(bytes); }
                    return "Downloads";
                } else {
                    File f = new File(getExternalFilesDir(null), name);
                    try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
                    return f.getParent();
                }
            } catch (Exception e) {
                return "";
            }
        }

        /** Replaces the list of upcoming reminders: JSON array of {t, id, k, title, text, cid, dt}. */
        @JavascriptInterface
        public void setPlan(String json) {
            try { Reminders.setPlan(MainActivity.this, json); } catch (Exception ignored) { }
        }

        /** What was done from a notification since the last call: JSON array of {cid, dt, s:"taken"|"later", at, to}. */
        @JavascriptInterface
        public String pullTaken() {
            try { return Reminders.pullTaken(MainActivity.this); } catch (Exception e) { return "[]"; }
        }

        /** Doses answered in the app: removes their notifications and full-screen alerts. JSON [[cid, dt], …] */
        @JavascriptInterface
        public void dismiss(String json) {
            try { Reminders.dismiss(MainActivity.this, json); } catch (Exception ignored) { }
        }

        /** Home-screen widget data: {list:[{cid, dt, w, name, amt}]} */
        @JavascriptInterface
        public void setWidget(String json) {
            try { Reminders.setWidget(MainActivity.this, json); } catch (Exception ignored) { }
        }

        /** Opens the phone's print screen for a page of HTML, where "Save as PDF" makes the file. */
        @JavascriptInterface
        public void printHtml(final String html, final String title) {
            runOnUiThread(() -> {
                try {
                    final WebView w = new WebView(MainActivity.this);
                    printWeb = w; // keep it alive until printing starts
                    w.setWebViewClient(new WebViewClient() {
                        @Override
                        public void onPageFinished(WebView v, String url) {
                            android.print.PrintManager pm = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
                            if (pm == null) return;
                            android.print.PrintAttributes a = new android.print.PrintAttributes.Builder()
                                    .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).build();
                            pm.print(title, v.createPrintDocumentAdapter(title), a);
                        }
                    });
                    w.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "utf-8", null);
                } catch (Exception ignored) { }
            });
        }

        /** "ok" when full-screen alerts are allowed (Android 14 lets people switch them off). */
        @JavascriptInterface
        public String fullScreenStatus() {
            return Reminders.canFullScreen(MainActivity.this) ? "ok" : "off";
        }

        @JavascriptInterface
        public void askFullScreen() {
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 34) {
                        startActivity(new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", Uri.parse("package:" + getPackageName())));
                    }
                } catch (Exception e) {
                    openAppSettings();
                }
            });
        }

        /** "ok" when the app may show over other apps, so the alert fills the screen even while the phone is in use. */
        @JavascriptInterface
        public String overlayStatus() {
            if (Build.VERSION.SDK_INT < 23) return "ok";
            return android.provider.Settings.canDrawOverlays(MainActivity.this) ? "ok" : "off";
        }

        @JavascriptInterface
        public void askOverlay() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    openAppSettings();
                }
            });
        }

        @JavascriptInterface
        public String notifStatus() {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                return "denied";
            }
            return "granted";
        }

        @JavascriptInterface
        public void askNotifications() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
                }
            });
        }

        /** Downloads a web address as text (medicine lookup) and hands it to window.onNetText(id, ok, text). */
        @JavascriptInterface
        public void fetchText(final String id, final String url) {
            new Thread(() -> {
                String out = "";
                boolean ok = false;
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(25000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MedicineApp");
                    c.setRequestProperty("Accept", "application/json");
                    int code = c.getResponseCode();
                    InputStream src = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                    if (src != null) {
                        try (InputStream in = src; ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                            out = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                        }
                    }
                    ok = code >= 200 && code < 300;
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
                final String js = "window.onNetText&&window.onNetText(" + JSONObject.quote(id) + "," + ok + "," + JSONObject.quote(out) + ")";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            }).start();
        }
    }
}
