package cn.linkvideo.downloader;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WeiboResolver {
    private static final int MAX_IMAGES = 18;
    private static final String MOBILE_REFERER = "https://m.weibo.cn/";
    private static final String IMAGE_REFERER = "https://weibo.com/";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern VIDEO_OID = Pattern.compile("\\b1034:\\d{8,25}\\b");
    private static final Pattern POST_PATH = Pattern.compile(
            "^/(?:(?:detail|status|statuses|\\d{5,20})/)([a-zA-Z0-9]{5,25})(?:/|$)");
    private static final Pattern SHARE_PATH = Pattern.compile("/share/(\\d{8,25})\\.html");
    private static final Pattern QUERY_ID = Pattern.compile("(?:^|&)(?:weibo_id|id|mid)=([a-zA-Z0-9]{5,25})(?:&|$)");
    private static final Pattern RENDER_DATA = Pattern.compile("\\$render_data\\s*=\\s*\\[");
    private static final String READ_WEIBO_JS = "(function(){"
            + "var out={status:null,videos:[],images:[],title:document.title||''};"
            + "try{"
            + "var rd=window.$render_data;"
            + "if(rd&&rd[0]&&rd[0].status){out.status=rd[0].status;}"
            + "else if(rd&&rd.status){out.status=rd.status;}"
            + "}catch(e){}"
            + "try{"
            + "var vs=document.querySelectorAll('video,video source');"
            + "for(var i=0;i<vs.length;i++){var u=vs[i].currentSrc||vs[i].src;if(u&&u.indexOf('http')===0)out.videos.push(u);}"
            + "var imgs=document.querySelectorAll('img');"
            + "for(var j=0;j<imgs.length;j++){"
            + "var src=imgs[j].currentSrc||imgs[j].src||'';"
            + "if(src.indexOf('sinaimg.cn')!==-1&&src.indexOf('tvax')===-1&&src.indexOf('tva')===-1"
            + "&&src.indexOf('face.t.sinajs')===-1&&src.indexOf('crop.')===-1){"
            + "out.images.push(src.replace(/\\/(orj360|orj480|mw690|bmiddle|thumbnail)\\//,'/large/'));}"
            + "}"
            + "}catch(e){}"
            + "try{return JSON.stringify(out);}catch(e){return '{}';}"
            + "})()";

    static List<MediaFile> resolve(Context context, URI input) throws IOException {
        Result result = new Result();
        String oid = findOid(input);
        if (oid != null) {
            fetchVideoComponent(oid, result);
            List<MediaFile> files = finalizeMedia(result);
            if (!files.isEmpty()) return files;
        }

        String postId = findPostId(input);
        URI finalPage = input;
        if (postId == null) {
            try {
                Http.Page page = Http.page(input, null, Links.Platform.WEIBO, null);
                finalPage = page.url;
                oid = findOid(finalPage);
                if (oid != null) {
                    fetchVideoComponent(oid, result);
                    List<MediaFile> files = finalizeMedia(result);
                    if (!files.isEmpty()) return files;
                }
                postId = findPostId(finalPage);
                collectHtmlFallback(page.body, page.url, result);
            } catch (IOException error) {
                result.lastError = error;
            }
        }

        if (postId != null) {
            fetchMobileShow(postId, result);
            if (result.isEmpty()) fetchMobileDetail(postId, result);
            if (result.isEmpty()) fetchDesktopAjax(postId, result);
        }

        if (result.isEmpty() && !Thread.currentThread().isInterrupted()) {
            String webUrl = postId != null
                    ? "https://m.weibo.cn/detail/" + postId : finalPage.toString();
            try {
                fetchViaWebView(context, webUrl, result);
            } catch (IOException error) {
                result.lastError = error;
            }
            if (result.isEmpty() && postId != null) {
                // Retry API once after WebView completes Sina visitor cookie handshake.
                fetchMobileShow(postId, result);
            }
        }

        if (result.videoUrls.isEmpty() && result.objectId != null) {
            fetchVideoComponent(result.objectId, result);
        }

        List<MediaFile> files = finalizeMedia(result);
        if (!files.isEmpty()) return files;

        String message = "微博未提供可保存的公开图片或视频。请确认链接指向单条公开微博，若打不开可尝试重新复制分享链接。";
        if (result.lastError != null && result.lastError.getMessage() != null
                && result.lastError.getMessage().startsWith("网站返回 HTTP")) {
            message += "\n" + result.lastError.getMessage();
        }
        throw new IOException(message, result.lastError);
    }

    private static void fetchMobileShow(String postId, Result result) {
        String referer = "https://m.weibo.cn/detail/" + postId;
        try {
            String body = getWithCookies("https://m.weibo.cn/statuses/show?id=" + encode(postId), referer);
            if (body == null) return;
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data != null) extractMobileStatus(data, result);
        } catch (IOException error) {
            result.lastError = error;
        } catch (JSONException ignored) {
            // Fall through to detail page / WebView fallback.
        }
    }

    private static void fetchMobileDetail(String postId, Result result) {
        String url = "https://m.weibo.cn/detail/" + postId;
        try {
            String body = getWithCookies(url, MOBILE_REFERER);
            if (body == null) return;
            Matcher matcher = RENDER_DATA.matcher(body);
            if (matcher.find()) {
                try {
                    Object parsed = new org.json.JSONTokener(body.substring(matcher.end() - 1)).nextValue();
                    if (parsed instanceof JSONArray && ((JSONArray) parsed).length() > 0) {
                        JSONObject first = ((JSONArray) parsed).optJSONObject(0);
                        if (first != null) {
                            JSONObject status = first.optJSONObject("status");
                            if (status != null) extractMobileStatus(status, result);
                        }
                    }
                } catch (JSONException ignored) {
                    // Continue with generic HTML collection.
                }
            }
            if (result.isEmpty()) collectHtmlFallback(body, URI.create(url), result);
        } catch (IOException error) {
            result.lastError = error;
        }
    }

    private static void fetchDesktopAjax(String postId, Result result) {
        try {
            String body = getWithCookies("https://weibo.com/ajax/statuses/show?id=" + encode(postId),
                    IMAGE_REFERER);
            if (body == null) return;
            JSONObject status = new JSONObject(body);
            if (status.optInt("ok", 1) == 0 && !status.has("pic_infos") && !status.has("page_info")) return;
            extractDesktopStatus(status, result);
        } catch (IOException error) {
            result.lastError = error;
        } catch (JSONException ignored) {
            // Ignore non-JSON login redirects.
        }
    }

    private static String getWithCookies(String address, String referer) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(address).toURL().openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("User-Agent", Http.USER_AGENT);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (referer != null) conn.setRequestProperty("Referer", referer);
            String cookie = cookieFor(address);
            if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
            int status = conn.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                return null;
            }
            if (status < 200 || status >= 300) throw new IOException("网站返回 HTTP " + status);
            try (InputStream input = conn.getInputStream()) {
                byte[] bytes = Http.read(input, 4 * 1024 * 1024 + 1);
                if (bytes.length > 4 * 1024 * 1024) return null;
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String cookieFor(String url) {
        try {
            return CookieManager.getInstance().getCookie(url);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static void fetchViaWebView(Context context, String url, Result result) throws IOException {
        WebSession session = new WebSession(context, url);
        MAIN.post(session::start);
        JSONObject payload;
        try {
            payload = session.future.get(18, TimeUnit.SECONDS);
        } catch (TimeoutException error) {
            throw new IOException("微博页面加载超时。", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("微博链接解析已中断。", error);
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            throw new IOException(cause == null ? "微博页面解析失败。" : cause.getMessage(), cause);
        } finally {
            MAIN.post(session::close);
        }

        if (payload == null) return;
        JSONObject status = payload.optJSONObject("status");
        if (status != null) extractMobileStatus(status, result);
        if (result.isEmpty()) {
            String pageTitle = payload.optString("title");
            if (!pageTitle.isEmpty()) result.setTitle(pageTitle);
            JSONArray videos = payload.optJSONArray("videos");
            if (videos != null) {
                for (int i = 0; i < videos.length(); i++) result.addVideo(videos.optString(i), MOBILE_REFERER);
            }
            JSONArray images = payload.optJSONArray("images");
            if (images != null) {
                for (int i = 0; i < images.length(); i++) result.addImage(images.optString(i));
            }
        }
    }

    private static void extractMobileStatus(JSONObject status, Result result) {
        result.setTitle(stripHtml(status.optString("status_title", status.optString("text"))));
        extractPicsArray(status.optJSONArray("pics"), result);
        extractPageInfo(status.optJSONObject("page_info"), result);
        if (result.isEmpty()) {
            JSONObject retweeted = status.optJSONObject("retweeted_status");
            if (retweeted != null) {
                if (result.title.equals("微博媒体")) {
                    result.setTitle(stripHtml(retweeted.optString("status_title", retweeted.optString("text"))));
                }
                extractPicsArray(retweeted.optJSONArray("pics"), result);
                extractPageInfo(retweeted.optJSONObject("page_info"), result);
            }
        }
    }

    private static void extractDesktopStatus(JSONObject status, Result result) {
        result.setTitle(stripHtml(status.optString("text_raw", status.optString("text"))));
        extractDesktopPics(status, result);
        extractPageInfo(status.optJSONObject("page_info"), result);
        if (result.isEmpty()) {
            JSONObject retweeted = status.optJSONObject("retweeted_status");
            if (retweeted != null) {
                extractDesktopPics(retweeted, result);
                extractPageInfo(retweeted.optJSONObject("page_info"), result);
            }
        }
    }

    private static void extractPicsArray(JSONArray pics, Result result) {
        if (pics == null) return;
        for (int i = 0; i < pics.length() && result.images.size() < MAX_IMAGES; i++) {
            JSONObject pic = pics.optJSONObject(i);
            if (pic == null) continue;
            JSONObject large = pic.optJSONObject("large");
            String url = large != null ? large.optString("url") : "";
            if (url.isEmpty()) url = pic.optString("url");
            result.addImage(url);
        }
    }

    private static void extractDesktopPics(JSONObject status, Result result) {
        JSONObject picInfos = status.optJSONObject("pic_infos");
        if (picInfos == null) return;
        JSONArray picIds = status.optJSONArray("pic_ids");
        if (picIds != null) {
            for (int i = 0; i < picIds.length() && result.images.size() < MAX_IMAGES; i++) {
                addDesktopPic(picInfos.optJSONObject(picIds.optString(i)), result);
            }
        } else {
            Iterator<String> keys = picInfos.keys();
            while (keys.hasNext() && result.images.size() < MAX_IMAGES) {
                addDesktopPic(picInfos.optJSONObject(keys.next()), result);
            }
        }
    }

    private static void addDesktopPic(JSONObject info, Result result) {
        if (info == null) return;
        String[] sizes = {"largest", "original", "mw2000", "large", "bmiddle"};
        for (String size : sizes) {
            JSONObject variant = info.optJSONObject(size);
            if (variant != null) {
                String url = variant.optString("url");
                if (!url.isEmpty()) {
                    result.addImage(url);
                    return;
                }
            }
        }
    }

    private static void extractPageInfo(JSONObject pageInfo, Result result) {
        if (pageInfo == null) return;
        String oid = pageInfo.optString("object_id");
        if (VIDEO_OID.matcher(oid).matches()) result.objectId = oid;
        String pageTitle = pageInfo.optString("title", pageInfo.optString("page_title"));
        if (!pageTitle.isEmpty()) result.setTitle(pageTitle);

        JSONObject urls = pageInfo.optJSONObject("urls");
        if (urls != null) {
            String[] preferred = {"mp4_1080p_mp4", "mp4_720p_mp4", "mp4_hd_mp4", "mp4_ld_mp4"};
            for (String key : preferred) result.addVideo(urls.optString(key), MOBILE_REFERER);
            Iterator<String> keys = urls.keys();
            while (keys.hasNext()) result.addVideo(urls.optString(keys.next()), MOBILE_REFERER);
        }
        JSONObject mediaInfo = pageInfo.optJSONObject("media_info");
        if (mediaInfo != null) {
            String[] keys = {"mp4_1080p_mp4", "mp4_720p_mp4", "mp4_hd_url", "stream_url_hd",
                    "stream_url", "mp4_sd_url", "mp4_ld_url"};
            for (String key : keys) result.addVideo(mediaInfo.optString(key), MOBILE_REFERER);
            JSONArray playbackList = mediaInfo.optJSONArray("playback_list");
            if (playbackList != null) {
                for (int i = 0; i < playbackList.length(); i++) {
                    JSONObject item = playbackList.optJSONObject(i);
                    JSONObject playInfo = item == null ? null : item.optJSONObject("play_info");
                    if (playInfo != null) result.addVideo(playInfo.optString("url"), MOBILE_REFERER);
                }
            }
        }
    }

    private static void fetchVideoComponent(String oid, Result result) {
        String origin = "https://h5.video.weibo.com";
        String path = "/show/" + oid;
        String referer = origin + path;
        String form = "data=" + encode("{\"Component_Play_Playinfo\":{\"oid\":\"" + oid + "\"}}");
        try {
            Http.Page response = Http.page(URI.create(origin + "/api/component?page=" + encode(path)),
                    referer, Links.Platform.WEIBO, form.getBytes(StandardCharsets.UTF_8));
            JSONObject video = new JSONObject(response.body).getJSONObject("data")
                    .getJSONObject("Component_Play_Playinfo");
            if (video.optBoolean("is_paid") || video.optBoolean("live")) return;
            result.setTitle(video.optString("title"));
            JSONObject urls = video.optJSONObject("urls");
            if (urls != null) {
                Iterator<String> keys = urls.keys();
                while (keys.hasNext()) result.addVideo(urls.optString(keys.next()), referer);
            }
            result.addVideo(video.optString("stream_url"), referer);
        } catch (IOException error) {
            result.lastError = error;
        } catch (JSONException ignored) {
            // Component response unavailable.
        }
    }

    private static void collectHtmlFallback(String body, URI page, Result result) {
        VideoResolver.Sources sources = new VideoResolver.Sources(Links.Platform.WEIBO);
        VideoResolver.collect(body, page, sources);
        if (!sources.title.equals("微博视频")) result.setTitle(sources.title);
        if (sources.weiboObject != null) result.objectId = sources.weiboObject;
        for (Map.Entry<URI, String> entry : sources.urls.entrySet()) {
            result.videoUrls.putIfAbsent(entry.getKey(), entry.getValue());
        }
    }

    private static List<MediaFile> finalizeMedia(Result result) {
        List<MediaFile> files = new ArrayList<>();
        int attempts = 0;
        for (Map.Entry<URI, String> entry : result.videoUrls.entrySet()) {
            if (++attempts > 8) break;
            try {
                MediaFile video = VideoResolver.probe(entry.getKey(), entry.getValue(),
                        result.title, Links.Platform.WEIBO);
                if (video != null) {
                    files.add(video);
                    return files;
                }
            } catch (IOException error) {
                result.lastError = error;
            }
        }
        int index = 0;
        for (URI image : result.images) {
            String ext = imageExtension(image);
            String mime = imageMime(ext);
            String label = result.images.size() > 1
                    ? result.title + " (" + (++index) + ")" : result.title;
            files.add(new MediaFile(image, IMAGE_REFERER, label, Links.Platform.WEIBO, mime, ext));
        }
        return files;
    }

    private static String findOid(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        String query = uri.getQuery() == null ? "" : uri.getQuery();
        Matcher match = VIDEO_OID.matcher(path + " " + query);
        return match.find() ? match.group() : null;
    }

    private static String findPostId(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        Matcher share = SHARE_PATH.matcher(path);
        if (share.find()) return share.group(1);
        Matcher post = POST_PATH.matcher(path);
        if (post.matches()) return post.group(1);
        String query = uri.getRawQuery();
        if (query != null) {
            Matcher q = QUERY_ID.matcher(query);
            if (q.find()) return q.group(1);
        }
        return null;
    }

    private static String imageExtension(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".gif")) return ".gif";
        if (path.endsWith(".png")) return ".png";
        if (path.endsWith(".webp")) return ".webp";
        return ".jpg";
    }

    private static String imageMime(String ext) {
        switch (ext) {
            case ".gif": return "image/gif";
            case ".png": return "image/png";
            case ".webp": return "image/webp";
            default: return "image/jpeg";
        }
    }

    private static String stripHtml(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("<[^>]+>", " ").replace("&nbsp;", " ")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&lt;", "<")
                .replace("&gt;", ">").replaceAll("\\s+", " ").trim();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static final class Result {
        final Map<URI, String> videoUrls = new LinkedHashMap<>();
        final Set<URI> images = new LinkedHashSet<>();
        String title = "微博媒体";
        String objectId;
        IOException lastError;

        boolean isEmpty() {
            return videoUrls.isEmpty() && images.isEmpty();
        }

        void setTitle(String value) {
            if (value == null) return;
            String cleaned = value.replaceAll("\\s+", " ").trim();
            if (!cleaned.isEmpty() && title.equals("微博媒体")) {
                title = cleaned.length() > 60 ? cleaned.substring(0, 60) : cleaned;
            }
        }

        void addImage(String raw) {
            if (raw == null || raw.trim().isEmpty() || images.size() >= MAX_IMAGES) return;
            URI uri = Links.https(raw.trim());
            if (uri != null) images.add(uri);
        }

        void addVideo(String raw, String referer) {
            if (raw == null || raw.trim().isEmpty() || videoUrls.size() >= 16) return;
            URI uri = Links.https(raw.trim());
            if (uri == null) return;
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            if (path.matches(".*\\.(?:jpe?g|png|gif|webp|avif|svg|m3u8|mpd|m4a)$")) return;
            videoUrls.putIfAbsent(uri, referer);
        }
    }

    private static final class WebSession {
        final CompletableFuture<JSONObject> future = new CompletableFuture<>();
        final Context context;
        final String url;
        final Runnable poll = this::inspect;
        WebView view;

        WebSession(Context context, String url) {
            this.context = context;
            this.url = url;
        }

        @SuppressLint("SetJavaScriptEnabled")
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

                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                        Uri uri = request.getUrl();
                        String scheme = uri.getScheme();
                        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                            return true;
                        }
                        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                        return !(host.equals("weibo.cn") || host.endsWith(".weibo.cn")
                                || host.equals("weibo.com") || host.endsWith(".weibo.com")
                                || host.equals("sina.com.cn") || host.endsWith(".sina.com.cn")
                                || host.equals("sina.cn") || host.endsWith(".sina.cn"));
                    }

                    @Override
                    public void onPageFinished(WebView webView, String loadedUrl) {
                        if (loadedUrl == null || future.isDone()) return;
                        String host = Uri.parse(loadedUrl).getHost();
                        if (host != null && host.toLowerCase(Locale.ROOT).contains("passport")) {
                            return;
                        }
                        XWebSession.flush();
                        MAIN.removeCallbacks(poll);
                        MAIN.postDelayed(poll, 500);
                    }
                });
                view.loadUrl(url);
            } catch (RuntimeException unavailable) {
                future.completeExceptionally(new IOException("系统 WebView 不可用。"));
            }
        }

        private void inspect() {
            if (view == null || future.isDone()) return;
            view.evaluateJavascript(READ_WEIBO_JS, raw -> {
                if (view == null || future.isDone()) return;
                try {
                    if (raw != null && raw.startsWith("\"")) {
                        String jsonText = new JSONArray("[" + raw + "]").getString(0);
                        JSONObject data = new JSONObject(jsonText);
                        boolean hasStatus = data.optJSONObject("status") != null;
                        JSONArray videos = data.optJSONArray("videos");
                        JSONArray images = data.optJSONArray("images");
                        boolean hasMedia = (videos != null && videos.length() > 0)
                                || (images != null && images.length() > 0);
                        if (hasStatus || hasMedia) {
                            XWebSession.flush();
                            future.complete(data);
                            return;
                        }
                    }
                } catch (JSONException ignored) {
                    // Page may still be redirecting through Sina Visitor System.
                }
                if (!future.isDone()) MAIN.postDelayed(poll, 800);
            });
        }

        void close() {
            MAIN.removeCallbacks(poll);
            if (view != null) {
                view.stopLoading();
                view.loadUrl("about:blank");
                view.destroy();
                view = null;
            }
        }
    }
}
