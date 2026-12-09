package com.diabloglory.mobile;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private WebView webView;
    private TextView status;
    private ProgressBar progress;
    private final ExecutorService probeExecutor = Executors.newSingleThreadExecutor();
    private volatile boolean pageLoaded = false;

    private final class DeviceIdentityBridge {
        @JavascriptInterface
        public String getDeviceId() {
            try {
                String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
                if (androidId == null) androidId = "unknown-device";
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(androidId.getBytes("UTF-8"));
                StringBuilder out = new StringBuilder();
                for (byte b : digest) out.append(String.format("%02x", b & 0xff));
                return out.toString();
            } catch (Exception e) {
                return "device-id-unavailable";
            }
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildScreen();
        requestNotificationPermission();
        startBackend();
        waitForBackend();
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF09070F);

        status = new TextView(this);
        status.setText("DIABLO GLORY  •  STARTING PHONE BACKEND");
        status.setTextColor(0xFFE9DDFB);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setPadding(16, 20, 16, 12);

        progress = new ProgressBar(this);
        progress.setIndeterminate(true);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF09070F);
        webView.setVerticalScrollBarEnabled(true);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        webView.setNestedScrollingEnabled(true);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setLoadsImagesAutomatically(true);
        webView.getSettings().setUseWideViewPort(true);
        webView.getSettings().setLoadWithOverviewMode(false);
        webView.getSettings().setSupportZoom(false);
        webView.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        webView.getSettings().setSupportMultipleWindows(false);
        webView.addJavascriptInterface(new DeviceIdentityBridge(), "DiabloDevice");
        webView.setOnTouchListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN || event.getAction() == MotionEvent.ACTION_MOVE) {
                view.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) { }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient());

        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        root.addView(progress, new LinearLayout.LayoutParams(-1, 5));
        root.addView(webView, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 88);
        }
    }

    private void startBackend() {
        Intent intent = new Intent(this, BackendService.class);
        try {
            ContextCompat.startForegroundService(this, intent);
        } catch (RuntimeException e) {
            status.setText("Could not start local backend: " + e.getMessage());
        }
    }

    private void waitForBackend() {
        probeExecutor.execute(() -> {
            boolean ready = false;
            for (int i = 0; i < 90 && !ready && !Thread.currentThread().isInterrupted(); i++) {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL("http://127.0.0.1:20000/api/ping").openConnection();
                    connection.setConnectTimeout(1200);
                    connection.setReadTimeout(1200);
                    connection.setRequestMethod("GET");
                    int code = connection.getResponseCode();
                    ready = code >= 200 && code < 500;
                } catch (Exception ignored) {
                    try { Thread.sleep(1000); } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            final boolean backendReady = ready;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.setVisibility(View.GONE);
                if (backendReady) {
                    status.setVisibility(View.GONE);
                    if (!pageLoaded) {
                        pageLoaded = true;
                        webView.loadUrl("http://127.0.0.1:20000/");
                    }
                } else {
                    status.setText("Backend did not start. Check the DIABLO GLORY notification for the startup error.");
                }
            });
        });
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        probeExecutor.shutdownNow();
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
