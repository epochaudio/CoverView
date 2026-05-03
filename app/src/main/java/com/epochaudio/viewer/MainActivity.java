package com.epochaudio.viewer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final String PREFS_NAME = "epoch_audio";
    private static final String KEY_URL = "url";

    private static final String DEFAULT_URL_HINT = "http://192.168.0.134:3666";
    private static final int ADMIN_HOTSPOT_DP = 72;
    private static final long ADMIN_LONG_PRESS_MS = 3000L;
    private static final long RETRY_DELAY_MS = 30000L;
    private static final int HTTP_ERROR_STATUS_START = 400;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private WebView webView;
    private View errorOverlay;
    private Runnable retryRunnable;
    private String currentUrl;
    private boolean pageHadMainFrameError;
    private boolean showingSetup;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WebView.setWebContentsDebuggingEnabled(false);
        configureWindow();

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        currentUrl = loadSavedUrl();
        if (currentUrl == null) {
            showSetup(false);
        } else {
            showViewer(currentUrl);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveMode();
        if (webView != null) {
            webView.requestFocus();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
        }
    }

    @Override
    public void onBackPressed() {
        if (showingSetup && currentUrl != null) {
            showViewer(currentUrl);
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        }
    }

    @Override
    protected void onDestroy() {
        cancelRetry();
        destroyWebView();
        super.onDestroy();
    }

    private void configureWindow() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        applyImmersiveMode();
    }

    private void applyImmersiveMode() {
        View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    private String loadSavedUrl() {
        String value = getPrefs().getString(KEY_URL, null);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value;
    }

    private void saveUrl(String url) {
        getPrefs().edit().putString(KEY_URL, url).apply();
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    private void showSetup(boolean canCancel) {
        showingSetup = true;
        cancelRetry();
        destroyWebView();
        root.removeAllViews();
        errorOverlay = null;

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(24), dp(24), dp(24), dp(24));
        panel.setBackgroundColor(Color.rgb(12, 14, 18));

        TextView title = new TextView(this);
        title.setText("设置封面服务地址");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, matchWidthWrapHeight());

        TextView subtitle = new TextView(this);
        subtitle.setText("请输入 Roon 封面本地 Web 服务地址");
        subtitle.setTextColor(Color.rgb(190, 196, 206));
        subtitle.setTextSize(14);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subtitleParams = matchWidthWrapHeight();
        subtitleParams.setMargins(0, dp(10), 0, dp(22));
        panel.addView(subtitle, subtitleParams);

        EditText urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setHint(DEFAULT_URL_HINT);
        urlInput.setTextColor(Color.rgb(24, 28, 34));
        urlInput.setHintTextColor(Color.rgb(120, 128, 140));
        urlInput.setText(currentUrl == null ? "" : currentUrl);
        urlInput.setSelectAllOnFocus(true);
        panel.addView(urlInput, matchWidthWrapHeight());

        Button saveButton = new Button(this);
        saveButton.setText("保存并打开");
        LinearLayout.LayoutParams saveParams = matchWidthWrapHeight();
        saveParams.setMargins(0, dp(18), 0, 0);
        panel.addView(saveButton, saveParams);

        if (canCancel) {
            Button cancelButton = new Button(this);
            cancelButton.setText("取消");
            LinearLayout.LayoutParams cancelParams = matchWidthWrapHeight();
            cancelParams.setMargins(0, dp(8), 0, 0);
            panel.addView(cancelButton, cancelParams);
            cancelButton.setOnClickListener(view -> showViewer(currentUrl));
        }

        saveButton.setOnClickListener(view -> {
            String normalizedUrl = normalizeUrl(urlInput.getText().toString());
            if (normalizedUrl == null) {
                urlInput.setError("请输入有效的 http 或 https 地址");
                return;
            }
            hideKeyboard(urlInput);
            currentUrl = normalizedUrl;
            saveUrl(normalizedUrl);
            showViewer(normalizedUrl);
        });

        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        root.addView(panel, panelParams);
        urlInput.requestFocus();
        urlInput.postDelayed(() -> {
            InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (manager != null) {
                manager.showSoftInput(urlInput, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 250L);
    }

    private void showViewer(String url) {
        if (url == null) {
            showSetup(false);
            return;
        }

        showingSetup = false;
        cancelRetry();
        destroyWebView();
        root.removeAllViews();
        errorOverlay = null;
        pageHadMainFrameError = false;

        webView = createConfiguredWebView();
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        root.addView(createAdminHotspot());

        webView.loadUrl(url);
        webView.requestFocus();
        applyImmersiveMode();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createConfiguredWebView() {
        WebView view = new WebView(this);
        view.setBackgroundColor(Color.BLACK);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setWebChromeClient(new WebChromeClient());
        view.setWebViewClient(new StableWebViewClient());

        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        return view;
    }

    private View createAdminHotspot() {
        View hotspot = new View(this);
        hotspot.setBackgroundColor(Color.TRANSPARENT);

        final Runnable[] adminOpenRunnable = new Runnable[1];
        hotspot.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    adminOpenRunnable[0] = () -> {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        showSetup(true);
                    };
                    handler.postDelayed(adminOpenRunnable[0], ADMIN_LONG_PRESS_MS);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!isInsideView(event, view)) {
                        cancelAdminOpen(adminOpenRunnable);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    cancelAdminOpen(adminOpenRunnable);
                    return true;
                default:
                    return true;
            }
        });

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                dp(ADMIN_HOTSPOT_DP),
                dp(ADMIN_HOTSPOT_DP),
                Gravity.TOP | Gravity.START
        );
        hotspot.setLayoutParams(params);
        return hotspot;
    }

    private boolean isInsideView(MotionEvent event, View view) {
        return event.getX() >= 0
                && event.getY() >= 0
                && event.getX() <= view.getWidth()
                && event.getY() <= view.getHeight();
    }

    private void cancelAdminOpen(Runnable[] holder) {
        if (holder[0] != null) {
            handler.removeCallbacks(holder[0]);
            holder[0] = null;
        }
    }

    private void showLoadError(String message) {
        if (showingSetup) {
            return;
        }
        if (errorOverlay != null) {
            root.removeView(errorOverlay);
        }

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(28), dp(28), dp(28), dp(28));
        panel.setBackgroundColor(Color.argb(230, 8, 10, 14));

        TextView title = new TextView(this);
        title.setText("封面服务暂时不可用");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, matchWidthWrapHeight());

        TextView details = new TextView(this);
        details.setText(message + "\n\nApp 会每 30 秒自动重试。");
        details.setTextColor(Color.rgb(196, 202, 212));
        details.setTextSize(14);
        details.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams detailsParams = matchWidthWrapHeight();
        detailsParams.setMargins(0, dp(12), 0, dp(18));
        panel.addView(details, detailsParams);

        Button retryButton = new Button(this);
        retryButton.setText("立即重试");
        panel.addView(retryButton, matchWidthWrapHeight());
        retryButton.setOnClickListener(view -> reloadCurrentUrl());

        Button settingsButton = new Button(this);
        settingsButton.setText("修改地址");
        LinearLayout.LayoutParams settingsParams = matchWidthWrapHeight();
        settingsParams.setMargins(0, dp(8), 0, 0);
        panel.addView(settingsButton, settingsParams);
        settingsButton.setOnClickListener(view -> showSetup(true));

        errorOverlay = panel;
        root.addView(errorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        scheduleRetry();
        applyImmersiveMode();
    }

    private void reloadCurrentUrl() {
        cancelRetry();
        if (webView != null && currentUrl != null) {
            webView.loadUrl(currentUrl);
        }
    }

    private void scheduleRetry() {
        cancelRetry();
        retryRunnable = this::reloadCurrentUrl;
        handler.postDelayed(retryRunnable, RETRY_DELAY_MS);
    }

    private void cancelRetry() {
        if (retryRunnable != null) {
            handler.removeCallbacks(retryRunnable);
            retryRunnable = null;
        }
    }

    private void hideErrorOverlay() {
        cancelRetry();
        if (errorOverlay != null) {
            root.removeView(errorOverlay);
            errorOverlay = null;
        }
    }

    private void destroyWebView() {
        if (webView == null) {
            return;
        }
        WebView oldWebView = webView;
        webView = null;
        if (oldWebView.getParent() instanceof ViewGroup) {
            ((ViewGroup) oldWebView.getParent()).removeView(oldWebView);
        }
        oldWebView.stopLoading();
        oldWebView.setWebChromeClient(null);
        oldWebView.setWebViewClient(null);
        oldWebView.destroy();
    }

    private String normalizeUrl(String rawUrl) {
        if (rawUrl == null) {
            return null;
        }
        String value = rawUrl.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.contains("://")) {
            value = "http://" + value;
        }

        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.trim().isEmpty()) {
            return null;
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return null;
        }
        return uri.toString();
    }

    private boolean shouldBlockExternalScheme(Uri uri) {
        if (uri == null || uri.getScheme() == null) {
            return true;
        }
        String scheme = uri.getScheme().toLowerCase();
        return !"http".equals(scheme) && !"https".equals(scheme);
    }

    private LinearLayout.LayoutParams matchWidthWrapHeight() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard(View view) {
        InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private final class StableWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return shouldBlockExternalScheme(request.getUrl());
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            pageHadMainFrameError = false;
            hideErrorOverlay();
            applyImmersiveMode();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (!pageHadMainFrameError) {
                hideErrorOverlay();
            }
            applyImmersiveMode();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) {
                pageHadMainFrameError = true;
                String message = "无法连接到 " + currentUrl;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && error != null) {
                    message = message + "\n" + error.getDescription();
                }
                showLoadError(message);
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            if (request.isForMainFrame()
                    && errorResponse != null
                    && errorResponse.getStatusCode() >= HTTP_ERROR_STATUS_START) {
                pageHadMainFrameError = true;
                showLoadError("服务返回 HTTP " + errorResponse.getStatusCode() + "：" + currentUrl);
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            pageHadMainFrameError = true;
            handler.cancel();
            showLoadError("HTTPS 证书校验失败：" + currentUrl);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (webView == view) {
                webView = null;
            }
            root.removeView(view);
            view.destroy();
            showLoadError("WebView 渲染进程已重建：" + currentUrl);
            handler.postDelayed(() -> {
                if (!showingSetup && currentUrl != null) {
                    showViewer(currentUrl);
                }
            }, 1000L);
            return true;
        }
    }
}
