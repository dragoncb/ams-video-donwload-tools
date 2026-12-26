package cn.linkvideo.downloader;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class XWebResolver {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String HOOK_JS = "(function(){"
            + "if(window.__xHooked||!window.__xBridge)return;"
            + "window.__xHooked=true;"
            + "function interesting(u){"
            + "if(!u)return false;"
            + "var s=String(u);"
            + "return s.indexOf('/graphql/')!==-1&&("
            + "s.indexOf('TweetDetail')!==-1||"
            + "s.indexOf('TweetResultByRestId')!==-1||"
            + "s.indexOf('TweetResultsByRestIds')!==-1||"
            + "s.indexOf('FocalTweet')!==-1);"
            + "}"
            + "var origOpen=XMLHttpRequest.prototype.open;"
            + "var origSend=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,u){this.__xUrl=u;return origOpen.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(){"
            + "if(interesting(this.__xUrl)){"
            + "this.addEventListener('load',function(){"
            + "try{if(this.status===200&&typeof this.responseText==='string'&&this.responseText.length<4000000){"
            + "window.__xBridge.onJson(this.responseText);"
            + "}}catch(e){}"
            + "});}"
            + "return origSend.apply(this,arguments);"
            + "};"
            + "if(window.fetch){"
            + "var origFetch=window.fetch;"
            + "window.fetch=function(input){"
            + "var u=typeof input==='string'?input:(input&&input.url?input.url:'');"
            + "var p=origFetch.apply(this,arguments);"
            + "if(interesting(u)){"
            + "p.then(function(res){"
            + "if(res&&res.ok){res.clone().text().then(function(t){"
            + "if(t&&t.length<4000000)window.__xBridge.onJson(t);"
            + "}).catch(function(){});}"
            + "}).catch(function(){});}"
            + "return p;"
            + "};}"
            + "})();";

    static List<MediaFile> resolve(Context context, String postId) throws IOException {
        Session session = new Session(context, postId);
        MAIN.post(session::start);
        try {
            return session.files.get(22, TimeUnit.SECONDS);
        } catch (TimeoutException error) {
            throw new IOException("X 页面加载超时，未获取到可下载的图片或视频。请确认网络正常且该帖子可见。", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("X 链接解析已中断。", error);
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            throw new IOException(cause == null ? "X 链接解析失败。" : cause.getMessage(), cause);
        } finally {
            MAIN.post(session::close);
        }
    }

    private static final class Session {
        final CompletableFuture<List<MediaFile>> files = new CompletableFuture<>();
        final Context context;
        final String postId;
        final Runnable noMediaTimeout = this::failNoMedia;
        WebView view;
        boolean hookedForLoad;
        volatile boolean tweetSeen;

        Session(Context context, String postId) {
            this.context = context;
            this.postId = postId;
        }

        @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
        void start() {
            try {
                view = new WebView(context);
                WebSettings settings = view.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setDatabaseEnabled(true);
                settings.setAllowFileAccess(false);
                settings.setAllowContentAccess(false);
                settings.setMediaPlaybackRequiresUserGesture(true);
                settings.setBlockNetworkImage(true);
                settings.setUserAgentString(XWebSession.userAgent(context));

                CookieManager cookies = CookieManager.getInstance();
                cookies.setAcceptCookie(true);
                cookies.setAcceptThirdPartyCookies(view, true);

                view.addJavascriptInterface(new Bridge(), "__xBridge");
                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                        Uri uri = request.getUrl();
                        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                        boolean allowed = "https".equalsIgnoreCase(uri.getScheme())
                                && (host.equals("x.com") || host.endsWith(".x.com")
                                || host.equals("twitter.com") || host.endsWith(".twitter.com"));
                        return !allowed;
                    }

                    @Override
                    public void onPageStarted(WebView webView, String url, Bitmap favicon) {
                        hookedForLoad = false;
                        checkLoginRedirect(url);
                        injectHook();
                    }

                    @Override
                    public void onLoadResource(WebView webView, String url) {
                        if (!hookedForLoad) {
                            hookedForLoad = true;
                            injectHook();
                        }
                    }

                    @Override
                    public void onPageFinished(WebView webView, String url) {
                        checkLoginRedirect(url);
                        injectHook();
                    }

                    @Override
                    public void doUpdateVisitedHistory(WebView webView, String url, boolean isReload) {
                        checkLoginRedirect(url);
                    }
                });
                view.loadUrl("https://x.com/i/status/" + postId);
            } catch (RuntimeException unavailable) {
                files.completeExceptionally(new IOException("系统 WebView 不可用，暂时无法解析 X 页面。"));
            }
        }

        private void injectHook() {
            if (view == null || files.isDone()) return;
            view.evaluateJavascript(HOOK_JS, null);
        }

        private void checkLoginRedirect(String url) {
            if (url == null || files.isDone()) return;
            Uri uri = Uri.parse(url);
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            if (path.startsWith("/i/flow/login") || path.startsWith("/login")) {
                files.completeExceptionally(new IOException("X 登录状态已失效，请点右上角「X 账号」重新登录。"));
            }
        }

        private void failNoMedia() {
            if (tweetSeen && !files.isDone()) {
                files.completeExceptionally(new IOException("这条 X 帖子没有包含可下载的图片或 MP4 视频。"));
            }
        }

        void close() {
            MAIN.removeCallbacks(noMediaTimeout);
            if (view != null) {
                view.removeJavascriptInterface("__xBridge");
                view.stopLoading();
                view.loadUrl("about:blank");
                view.destroy();
                view = null;
            }
        }

        private final class Bridge {
            @JavascriptInterface
            public void onJson(String payload) {
                if (payload == null || payload.isEmpty() || files.isDone()) return;
                try {
                    XPostMedia.GraphQlResult result = XPostMedia.readGraphQl(new JSONObject(payload), postId);
                    if (!result.files.isEmpty()) {
                        files.complete(result.files);
                    } else if (result.tweetFound && result.hlsOnly) {
                        files.completeExceptionally(
                                new IOException("这条 X 帖子只提供了分段视频流（HLS），暂不支持直接保存。"));
                    } else if (result.tweetFound) {
                        tweetSeen = true;
                        MAIN.removeCallbacks(noMediaTimeout);
                        MAIN.postDelayed(noMediaTimeout, 2500);
                    }
                } catch (JSONException ignored) {
                    // Ignore non-JSON or unrelated payloads.
                }
            }
        }
    }
}
