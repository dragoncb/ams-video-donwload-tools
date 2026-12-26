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
import java.net.URI;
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

final class XhsResolver {
    private static final int MAX_IMAGES = 18;
    private static final String REFERER = "https://www.xiaohongshu.com/";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern UNDEFINED_VALUE = Pattern.compile("(?<=[:\\[,])\\s*undefined\\b");
    private static final Pattern META_TAG = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile(
            "([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final String READ_STATE_JS = "(function(){"
            + "var out={state:null,title:document.title||'',videos:[],images:[]};"
            + "try{"
            + "var s=window.__INITIAL_STATE__;"
            + "if(s){"
            + "if(s.note&&s.note.noteDetailMap){out.state={note:{noteDetailMap:s.note.noteDetailMap}};}"
            + "else if(s.noteData){out.state={noteData:s.noteData};}"
            + "}"
            + "}catch(e){}"
            + "try{"
            + "var vs=document.querySelectorAll('video,video source');"
            + "for(var i=0;i<vs.length;i++){var u=vs[i].currentSrc||vs[i].src;if(u&&u.indexOf('http')===0)out.videos.push(u);}"
            + "var imgs=document.querySelectorAll('img');"
            + "for(var j=0;j<imgs.length;j++){"
            + "var src=imgs[j].currentSrc||imgs[j].src||'';"
            + "if(src.indexOf('xhscdn.com')!==-1&&src.indexOf('avatar')===-1&&src.indexOf('fe-platform')===-1){"
            + "out.images.push(src);}"
            + "}"
            + "}catch(e){}"
            + "try{return JSON.stringify(out);}catch(e){return '{}';}"
            + "})()";

    static List<MediaFile> resolve(Context context, URI input) throws IOException {
        URI targetUrl = input;
        IOException httpError = null;
        try {
            Http.Page page = Http.page(input, null, Links.Platform.XIAOHONGSHU, null);
            targetUrl = page.url;
            Result parsed = new Result();
            parseInitialStateHtml(page.body, parsed);
            if (parsed.isEmpty()) parseMetaFallback(page.body, parsed);
            List<MediaFile> files = finalizeMedia(parsed);
            if (!files.isEmpty()) return files;
        } catch (IOException error) {
            httpError = error;
        }

        if (Thread.currentThread().isInterrupted()) {
            throw httpError != null ? httpError : new IOException("小红书链接解析已中断。");
        }

        try {
            Result webResult = fetchViaWebView(context, targetUrl);
            List<MediaFile> files = finalizeMedia(webResult);
            if (!files.isEmpty()) return files;
        } catch (IOException webError) {
            if (httpError == null) httpError = webError;
        }

        String message = "小红书未提供可保存的公开图片或视频。请确认分享链接指向单篇公开笔记，或重新复制分享链接后重试。";
        if (httpError != null && httpError.getMessage() != null
                && httpError.getMessage().startsWith("网站返回 HTTP")) {
            message += "\n" + httpError.getMessage();
        }
        throw new IOException(message, httpError);
    }

    private static void parseInitialStateHtml(String html, Result result) {
        String marker = "window.__INITIAL_STATE__=";
        int start = html.indexOf(marker);
        if (start < 0) return;
        int jsonStart = start + marker.length();
        int scriptEnd = html.indexOf("</script>", jsonStart);
        if (scriptEnd < 0) return;
        String raw = html.substring(jsonStart, scriptEnd).trim();
        while (raw.endsWith(";")) raw = raw.substring(0, raw.length() - 1).trim();
        String sanitized = UNDEFINED_VALUE.matcher(raw).replaceAll("null");
        try {
            extractFromState(new JSONObject(sanitized), result);
        } catch (JSONException ignored) {
            // Fall through to meta or WebView fallback.
        }
    }

    private static void extractFromState(JSONObject state, Result result) {
        JSONObject note = findNoteObject(state);
        if (note == null) return;
        String title = note.optString("title");
        if (title.isEmpty()) title = firstLine(note.optString("desc"));
        result.setTitle(title);

        JSONObject video = note.optJSONObject("video");
        if (video != null) extractVideo(video, result);

        JSONArray imageList = note.optJSONArray("imageList");
        if (imageList != null) extractImages(imageList, result);
    }

    private static JSONObject findNoteObject(JSONObject state) {
        JSONObject noteWrapper = state.optJSONObject("note");
        if (noteWrapper != null) {
            JSONObject detailMap = noteWrapper.optJSONObject("noteDetailMap");
            if (detailMap != null) {
                Iterator<String> keys = detailMap.keys();
                while (keys.hasNext()) {
                    JSONObject entry = detailMap.optJSONObject(keys.next());
                    JSONObject note = entry == null ? null : entry.optJSONObject("note");
                    if (isMediaNote(note)) return note;
                }
            }
        }
        JSONObject noteData = state.optJSONObject("noteData");
        if (noteData != null) {
            JSONObject data = noteData.optJSONObject("data");
            JSONObject inner = data == null ? null : data.optJSONObject("noteData");
            if (isMediaNote(inner)) return inner;
        }
        return findNoteRecursive(state, 0);
    }

    private static JSONObject findNoteRecursive(Object node, int depth) {
        if (node == null || depth > 8) return null;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (isMediaNote(obj)) return obj;
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                JSONObject found = findNoteRecursive(obj.opt(keys.next()), depth + 1);
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject found = findNoteRecursive(arr.opt(i), depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isMediaNote(JSONObject obj) {
        if (obj == null) return false;
        JSONArray images = obj.optJSONArray("imageList");
        if (images != null && images.length() > 0) return true;
        JSONObject video = obj.optJSONObject("video");
        return video != null && (video.has("media") || video.has("consumer"));
    }

    private static void extractVideo(JSONObject video, Result result) {
        JSONObject consumer = video.optJSONObject("consumer");
        if (consumer != null) {
            String key = consumer.optString("originVideoKey");
            if (!key.isEmpty()) {
                String cleanKey = key.startsWith("/") ? key.substring(1) : key;
                result.addVideo("https://sns-video-bd.xhscdn.com/" + cleanKey);
                result.addVideo("https://sns-video-hw.xhscdn.com/" + cleanKey);
            }
        }
        JSONObject media = video.optJSONObject("media");
        JSONObject stream = media == null ? null : media.optJSONObject("stream");
        if (stream != null) {
            String[] codecs = {"h264", "h265", "av1"};
            for (String codec : codecs) {
                JSONArray items = stream.optJSONArray(codec);
                if (items == null) continue;
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    result.addVideo(item.optString("masterUrl"));
                    JSONArray backups = item.optJSONArray("backupUrls");
                    if (backups != null) {
                        for (int j = 0; j < backups.length(); j++) {
                            result.addVideo(backups.optString(j));
                        }
                    }
                }
            }
        }
    }

    private static void extractImages(JSONArray imageList, Result result) {
        for (int i = 0; i < imageList.length() && result.images.size() < MAX_IMAGES; i++) {
            JSONObject item = imageList.optJSONObject(i);
            if (item == null) continue;
            String best = null;
            JSONArray infoList = item.optJSONArray("infoList");
            if (infoList != null) {
                for (int j = 0; j < infoList.length(); j++) {
                    JSONObject info = infoList.optJSONObject(j);
                    if (info == null) continue;
                    String url = info.optString("url");
                    if (url.isEmpty()) continue;
                    if ("WB_DFT".equalsIgnoreCase(info.optString("imageScene"))) {
                        best = url;
                        break;
                    }
                    if (best == null) best = url;
                }
            }
            if (best == null || best.isEmpty()) best = item.optString("urlDefault");
            if (best.isEmpty()) best = item.optString("url");
            if (best.isEmpty()) best = item.optString("urlPre");
            result.addImage(best);
        }
    }

    private static void parseMetaFallback(String html, Result result) {
        Matcher tags = META_TAG.matcher(html);
        while (tags.find()) {
            Map<String, String> attrs = new LinkedHashMap<>();
            Matcher matcher = ATTR.matcher(tags.group());
            while (matcher.find()) {
                String value = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
                attrs.put(matcher.group(1).toLowerCase(Locale.ROOT),
                        value == null ? matcher.group(4) : value);
            }
            String key = attrs.getOrDefault("property", attrs.get("name"));
            String content = attrs.get("content");
            if (key == null || content == null || content.isEmpty()) continue;
            if ("og:title".equalsIgnoreCase(key)) {
                result.setTitle(content.replaceFirst("\\s*-\\s*小红书$", ""));
            } else if ("og:video".equalsIgnoreCase(key) || "og:video:url".equalsIgnoreCase(key)) {
                result.addVideo(content);
            } else if ("og:image".equalsIgnoreCase(key)) {
                if (!content.contains("fe-platform") && !content.contains("logo")) {
                    result.addImage(content);
                }
            }
        }
    }

    private static Result fetchViaWebView(Context context, URI url) throws IOException {
        WebSession session = new WebSession(context, url.toString());
        MAIN.post(session::start);
        try {
            return session.future.get(16, TimeUnit.SECONDS);
        } catch (TimeoutException error) {
            throw new IOException("小红书页面加载超时。", error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("小红书链接解析已中断。", error);
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            throw new IOException(cause == null ? "小红书页面解析失败。" : cause.getMessage(), cause);
        } finally {
            MAIN.post(session::close);
        }
    }

    private static List<MediaFile> finalizeMedia(Result result) {
        List<MediaFile> files = new ArrayList<>();
        int attempts = 0;
        for (URI videoUrl : result.videoUrls) {
            if (++attempts > 8) break;
            try {
                MediaFile video = VideoResolver.probe(videoUrl, REFERER,
                        result.title, Links.Platform.XIAOHONGSHU);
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
            files.add(new MediaFile(image, REFERER, label, Links.Platform.XIAOHONGSHU, mime, ext));
        }
        return files;
    }

    private static String imageExtension(URI uri) {
        String lower = uri.toString().toLowerCase(Locale.ROOT);
        if (lower.contains(".png") || lower.contains("_png")) return ".png";
        if (lower.contains(".gif") || lower.contains("_gif")) return ".gif";
        if (lower.contains(".webp") || lower.contains("_webp")) return ".webp";
        return ".jpg";
    }

    private static String imageMime(String ext) {
        switch (ext) {
            case ".png": return "image/png";
            case ".gif": return "image/gif";
            case ".webp": return "image/webp";
            default: return "image/jpeg";
        }
    }

    private static String firstLine(String text) {
        if (text == null) return "";
        int newline = text.indexOf('\n');
        return (newline > 0 ? text.substring(0, newline) : text).trim();
    }

    private static final class Result {
        final Set<URI> videoUrls = new LinkedHashSet<>();
        final Set<URI> images = new LinkedHashSet<>();
        String title = "小红书笔记";
        IOException lastError;

        boolean isEmpty() {
            return videoUrls.isEmpty() && images.isEmpty();
        }

        void setTitle(String value) {
            if (value == null) return;
            String cleaned = value.replaceAll("\\s+", " ").trim();
            if (!cleaned.isEmpty() && title.equals("小红书笔记")) {
                title = cleaned.length() > 60 ? cleaned.substring(0, 60) : cleaned;
            }
        }

        void addImage(String raw) {
            if (raw == null || raw.trim().isEmpty() || images.size() >= MAX_IMAGES) return;
            URI uri = Links.https(raw.trim());
            if (uri != null) images.add(uri);
        }

        void addVideo(String raw) {
            if (raw == null || raw.trim().isEmpty() || videoUrls.size() >= 12) return;
            URI uri = Links.https(raw.trim());
            if (uri == null) return;
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            if (path.matches(".*\\.(?:jpe?g|png|gif|webp|avif|svg|m3u8|mpd)$")) return;
            videoUrls.add(uri);
        }
    }

    private static final class WebSession {
        final CompletableFuture<Result> future = new CompletableFuture<>();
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
                        return !(host.equals("xiaohongshu.com") || host.endsWith(".xiaohongshu.com")
                                || host.equals("xhslink.com") || host.endsWith(".xhslink.com"));
                    }

                    @Override
                    public void onPageFinished(WebView webView, String loadedUrl) {
                        MAIN.removeCallbacks(poll);
                        MAIN.postDelayed(poll, 700);
                    }
                });
                view.loadUrl(url);
            } catch (RuntimeException unavailable) {
                future.completeExceptionally(new IOException("系统 WebView 不可用。"));
            }
        }

        private void inspect() {
            if (view == null || future.isDone()) return;
            view.evaluateJavascript(READ_STATE_JS, raw -> {
                if (view == null || future.isDone()) return;
                try {
                    if (raw != null && raw.startsWith("\"")) {
                        String jsonText = new JSONArray("[" + raw + "]").getString(0);
                        JSONObject data = new JSONObject(jsonText);
                        Result parsed = new Result();
                        String pageTitle = data.optString("title").replaceFirst("\\s*-\\s*小红书$", "");
                        parsed.setTitle(pageTitle);
                        JSONObject state = data.optJSONObject("state");
                        if (state != null) extractFromState(state, parsed);
                        if (parsed.isEmpty()) {
                            JSONArray videos = data.optJSONArray("videos");
                            if (videos != null) {
                                for (int i = 0; i < videos.length(); i++) parsed.addVideo(videos.optString(i));
                            }
                            JSONArray images = data.optJSONArray("images");
                            if (images != null) {
                                for (int i = 0; i < images.length(); i++) parsed.addImage(images.optString(i));
                            }
                        }
                        if (!parsed.isEmpty()) {
                            future.complete(parsed);
                            return;
                        }
                    }
                } catch (JSONException ignored) {
                    // Page may still be hydrating.
                }
                if (!future.isDone()) MAIN.postDelayed(poll, 900);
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
