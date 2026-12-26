package cn.linkvideo.downloader;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public final class XLoginActivity extends Activity {
    private static final int INK = 0xff201d35;
    private static final int ACCENT = 0xff5840bd;
    private static final int LINE = 0xffe9e5f1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable pollLogin = new Runnable() {
        @Override
        public void run() {
            if (completed || webView == null) return;
            checkLoggedIn(webView.getUrl());
            if (!completed) handler.postDelayed(this, 1000);
        }
    };

    private FrameLayout webContainer;
    private WebView webView;
    private WebView popupView;
    private ProgressBar progress;
    private boolean completed;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(6), dp(8), dp(6));
        header.setBackgroundColor(Color.WHITE);

        Button close = headerButton("关闭", INK);
        close.setOnClickListener(view -> finish());
        header.addView(close, new LinearLayout.LayoutParams(-2, dp(44)));

        TextView title = new TextView(this);
        title.setText("登录 X 账号");
        title.setTextSize(17);
        title.setTextColor(INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        Button done = headerButton("完成", ACCENT);
        done.setOnClickListener(view -> {
            XWebSession.flush();
            if (XWebSession.loggedIn()) {
                completed = true;
                Toast.makeText(getApplicationContext(), "X 账号已登录", Toast.LENGTH_SHORT).show();
                finish();
            } else {
                Toast.makeText(this, "尚未检测到登录状态，请先完成 X 登录", Toast.LENGTH_SHORT).show();
            }
        });
        header.addView(done, new LinearLayout.LayoutParams(-2, dp(44)));
        root.addView(header);

        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        webContainer = new FrameLayout(this);
        try {
            webView = new WebView(this);
        } catch (RuntimeException unavailable) {
            Toast.makeText(getApplicationContext(), "系统 WebView 不可用，无法打开 X 登录页。", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        configureWebView(webView, true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (popupView == null) updateProgress(newProgress);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) return false;
                openPopup(resultMsg);
                return true;
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return blockNonHttp(request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                checkLoggedIn(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                checkLoggedIn(url);
            }
        });

        webContainer.addView(webView, new FrameLayout.LayoutParams(-1, -1));
        root.addView(webContainer, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        webView.loadUrl(XWebSession.LOGIN_URL);
        handler.postDelayed(pollLogin, 1500);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView(WebView view, boolean allowMultipleWindows) {
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(allowMultipleWindows);
        settings.setUserAgentString(XWebSession.userAgent(this));

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);
    }

    private void openPopup(Message resultMsg) {
        closePopup();
        WebView popup = new WebView(this);
        configureWebView(popup, false);
        popup.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                updateProgress(newProgress);
            }

            @Override
            public void onCloseWindow(WebView window) {
                closePopup();
                if (webView != null) checkLoggedIn(webView.getUrl());
            }
        });
        popup.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return blockNonHttp(request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                XWebSession.flush();
            }
        });
        popupView = popup;
        webContainer.addView(popup, new FrameLayout.LayoutParams(-1, -1));
        WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popup);
        resultMsg.sendToTarget();
    }

    private void closePopup() {
        if (popupView == null) return;
        WebView popup = popupView;
        popupView = null;
        webContainer.removeView(popup);
        popup.stopLoading();
        popup.destroy();
        progress.setVisibility(View.GONE);
    }

    private void updateProgress(int value) {
        progress.setVisibility(value < 100 ? View.VISIBLE : View.GONE);
        progress.setProgress(value);
    }

    private static boolean blockNonHttp(WebResourceRequest request) {
        Uri uri = request.getUrl();
        String scheme = uri.getScheme();
        return !"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme);
    }

    private void checkLoggedIn(String url) {
        if (completed || url == null) return;
        XWebSession.flush();
        if (!XWebSession.loggedIn()) return;
        Uri uri = Uri.parse(url);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        boolean onX = host.equals("x.com") || host.endsWith(".x.com")
                || host.equals("twitter.com") || host.endsWith(".twitter.com");
        if (!onX || path.startsWith("/i/flow/login") || path.startsWith("/login")
                || path.startsWith("/account/access")) {
            return;
        }
        completed = true;
        handler.removeCallbacks(pollLogin);
        closePopup();
        Toast.makeText(getApplicationContext(), "X 账号已登录", Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    public void onBackPressed() {
        if (popupView != null) {
            if (popupView.canGoBack()) popupView.goBack();
            else closePopup();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(pollLogin);
        XWebSession.flush();
        closePopup();
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private Button headerButton(String text, int color) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(color);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
