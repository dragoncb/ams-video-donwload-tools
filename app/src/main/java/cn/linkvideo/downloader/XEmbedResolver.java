package cn.linkvideo.downloader;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class XEmbedResolver {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String EMBED = "https://platform.twitter.com/embed/Tweet.html?dnt=true&lang=zh-cn&id=";
    private static final String READ_IMAGES = "(function(){"
            + "var images=document.querySelectorAll('a[href*=\"/photo/\"] img');"
            + "var text=(document.querySelector('#app') || document.body).textContent.trim();"
            + "return {missing:text==='未找到'||text==='Not found',photos:Array.from(images).filter(function(img){"
            + "var link=img.closest('a');return link && link.pathname.includes('/status/' + "
            + "new URL(location.href).searchParams.get('id') + '/photo/');"
            + "}).map(function(img){return img.currentSrc || img.src;})};})()";

    static String resolvePostId(URI input) throws IOException {
        URI post = input;
        if ("t.co".equalsIgnoreCase(post.getHost())) {
            try (Http.Response redirected = Http.open(post, null, false, Links.Platform.X, null)) {
                post = redirected.url;
            }
        }
        String id = XPostMedia.postId(post);
        if (id == null) throw new IOException("请发送一条 X 帖子的分享链接。");
        return id;
    }

    static List<MediaFile> resolve(Context context, String id) throws IOException {
        Embed request = new Embed(context, id);
        MAIN.post(request::start);
        try {
            return request.files.get(17, TimeUnit.SECONDS);
        } catch (TimeoutException error) {
            throw new IOException("X 没有返回可下载的公开图片或视频，请确认网络和帖子链接。", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("X 链接解析已中断。", error);
        } catch (ExecutionException error) {
            throw new IOException(error.getCause().getMessage(), error.getCause());
        } finally {
            MAIN.post(request::close);
        }
    }

    private static final class Embed {
        final CompletableFuture<List<MediaFile>> files = new CompletableFuture<>();
        final Context context;
        final String postId;
        final Runnable inspectPhotos = this::readPhotos;
        WebView view;

        Embed(Context context, String postId) {
            this.context = context;
            this.postId = postId;
        }

        void start() {
            try {
                view = new WebView(context);
                view.getSettings().setJavaScriptEnabled(true);
                view.getSettings().setAllowFileAccess(false);
                view.getSettings().setAllowContentAccess(false);
                view.getSettings().setMediaPlaybackRequiresUserGesture(true);
                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                        return request.isForMainFrame();
                    }

                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                        return readPublicResponse(request);
                    }

                    @Override
                    public void onPageFinished(WebView webView, String url) {
                        if ((EMBED + postId).equals(url)) MAIN.postDelayed(inspectPhotos, 1200);
                    }
                });
                view.loadUrl(EMBED + postId);
            } catch (RuntimeException unavailable) {
                files.completeExceptionally(new IOException("系统 WebView 不可用，暂时无法打开 X 的公开嵌入页。"));
            }
        }

        // The first-party embed chooses its request. Capture only the public media response
        // for this post, with the original URL and no account credentials.
        private WebResourceResponse readPublicResponse(WebResourceRequest request) {
            Uri url = request.getUrl();
            if (!"GET".equals(request.getMethod()) || !"https".equals(url.getScheme())
                    || !"cdn.syndication.twimg.com".equals(url.getHost())
                    || !"/tweet-result".equals(url.getPath())
                    || !postId.equals(url.getQueryParameter("id"))) return null;
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) URI.create(url.toString()).toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(6000);
                connection.setReadTimeout(6000);
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Origin", "https://platform.twitter.com");
                connection.setRequestProperty("Referer", "https://platform.twitter.com/");
                for (Map.Entry<String, String> header : request.getRequestHeaders().entrySet()) {
                    String name = header.getKey();
                    if ("Accept".equalsIgnoreCase(name) || "Origin".equalsIgnoreCase(name)
                            || "Referer".equalsIgnoreCase(name) || "User-Agent".equalsIgnoreCase(name)) {
                        connection.setRequestProperty(name, header.getValue());
                    }
                }
                if (connection.getResponseCode() != 200) return null;
                byte[] bytes;
                try (InputStream input = connection.getInputStream()) {
                    bytes = Http.read(input, 1024 * 1024 + 1);
                }
                if (bytes.length > 1024 * 1024) return null;
                JSONObject post = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                List<MediaFile> media = XPostMedia.read(post, postId);
                if (!media.isEmpty()) files.complete(media);
                String allowedOrigin = connection.getHeaderField("Access-Control-Allow-Origin");
                Map<String, String> headers = allowedOrigin == null ? Collections.emptyMap()
                        : Collections.singletonMap("Access-Control-Allow-Origin", allowedOrigin);
                return new WebResourceResponse("application/json", "UTF-8", 200, "OK", headers,
                        new ByteArrayInputStream(bytes));
            } catch (IOException | JSONException | IllegalArgumentException ignored) {
                return null;
            } finally {
                if (connection != null) connection.disconnect();
            }
        }

        private void readPhotos() {
            if (view == null || files.isDone()) return;
            view.evaluateJavascript(READ_IMAGES, value -> {
                if (view == null || files.isDone()) return;
                try {
                    JSONObject state = new JSONObject(value);
                    if (state.optBoolean("missing")) {
                        files.completeExceptionally(new IOException("X 的公开嵌入页无法查看这条帖子。"));
                        return;
                    }
                    JSONArray images = state.optJSONArray("photos");
                    List<MediaFile> photos = images == null ? Collections.emptyList()
                            : XPostMedia.fromPageImages(images, postId);
                    if (!photos.isEmpty()) files.complete(photos);
                } catch (JSONException ignored) {
                    // The embed can still be loading.
                }
                if (!files.isDone()) MAIN.postDelayed(inspectPhotos, 1000);
            });
        }

        void close() {
            MAIN.removeCallbacks(inspectPhotos);
            if (view != null) {
                view.stopLoading();
                view.destroy();
                view = null;
            }
        }
    }
}
