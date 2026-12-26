package cn.linkvideo.downloader;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VideoResolver {
    private static final Pattern DOUYIN_ID = Pattern.compile("/(?:share/|m/)?video/(\\d{8,25})(?:/|$)");
    private static final Pattern BILI_ID = Pattern.compile("/video/(BV[0-9A-Za-z]{10}|av\\d+)(?:/|$)");
    private static final Pattern WEIBO_VIDEO = Pattern.compile("\\b1034:\\d{8,25}\\b");
    private static final Pattern WEIBO_POST = Pattern.compile(
            "^/(?:(?:detail|status|\\d{5,20})/)([a-zA-Z0-9]{5,25})/?$");
    private static final Pattern VIDEO_TAG = Pattern.compile("<(?:video|source|meta)\\b[^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile(
            "([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern TITLE = Pattern.compile("<title\\b[^>]*>(.*?)</title>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern JSON_VALUE = Pattern.compile("^\\s*\"((?:\\\\.|[^\"\\\\]){0,8192})\"");

    static MediaFile resolve(URI input) throws IOException {
        Links.Platform platform = Links.platform(input);
        if (platform == Links.Platform.DIRECT) {
            MediaFile direct = probe(input, null, directTitle(input), platform);
            if (direct != null) return direct;
            throw new IOException("这个地址未返回 MP4、MOV 或 WebM 视频文件");
        }

        Sources sources = new Sources(platform);
        switch (platform) {
            case BILIBILI:
                URI biliPage = input;
                if (!BILI_ID.matcher(input.getPath()).find()) biliPage = sources.page(input);
                bilibili(biliPage, sources);
                break;
            case DOUYIN:
                URI douyinPage = input;
                if (!DOUYIN_ID.matcher(douyinPage.getPath()).find()
                        || douyinPage.getHost().equalsIgnoreCase("jingxuan.douyin.com")) {
                    douyinPage = sources.page(input);
                }
                Matcher douyin = DOUYIN_ID.matcher(douyinPage.getPath());
                if (sources.urls.isEmpty() && douyin.find()
                        && !douyinPage.getHost().endsWith("iesdouyin.com")) {
                    sources.page(URI.create("https://www.iesdouyin.com/share/video/" + douyin.group(1) + "/"));
                }
                break;
            case KUAISHOU:
                sources.page(input);
                break;
            case WEIBO:
                weibo(input, sources);
                break;
            default:
                throw new AssertionError(platform);
        }
        IOException lastError = sources.lastError;
        int attempts = 0;
        for (Map.Entry<URI, String> entry : sources.urls.entrySet()) {
            if (++attempts > 8) break;
            try {
                MediaFile video = probe(entry.getKey(), entry.getValue(), sources.title, platform);
                if (video != null) return video;
            } catch (IOException error) {
                lastError = error;
            }
        }
        String message = sources.urls.isEmpty()
                ? platform.label + "未提供可保存的公开视频文件。请确认链接指向单条公开视频。"
                : platform.label + "的视频文件暂时无法下载，请重新复制分享链接后重试。";
        if (lastError != null && lastError.getMessage() != null
                && lastError.getMessage().startsWith("网站返回 HTTP")) {
            message += "\n" + lastError.getMessage();
        }
        throw new IOException(message, lastError);
    }

    private static void bilibili(URI page, Sources sources) {
        Matcher id = BILI_ID.matcher(page.getPath());
        if (!id.find()) return;
        String number = id.group(1);
        boolean av = number.startsWith("av");
        String idParam = (av ? "aid=" : "bvid=") + (av ? number.substring(2) : number);
        String referer = "https://www.bilibili.com/video/" + number + "/";
        try {
            JSONObject detail = jsonGet("https://api.bilibili.com/x/web-interface/view?" + idParam,
                    referer, sources.platform);
            JSONObject metadata = detail.getJSONObject("data");
            sources.setTitle(metadata.optString("title"));
            int part = 1;
            Matcher index = Pattern.compile("(?:^|&)p=(\\d{1,5})(?:&|$)")
                    .matcher(page.getRawQuery() == null ? "" : page.getRawQuery());
            if (index.find()) part = Integer.parseInt(index.group(1));
            long cid = metadata.optLong("cid");
            JSONArray parts = metadata.optJSONArray("pages");
            if (parts != null && parts.length() > 1) {
                JSONObject selection = parts.optJSONObject(part - 1);
                if (selection == null) return;
                cid = selection.optLong("cid");
                sources.setTitle(sources.title + " P" + part + " " + selection.optString("part"));
            }
            if (cid <= 0) return;
            JSONObject play = jsonGet("https://api.bilibili.com/x/player/playurl?" + idParam
                    + "&cid=" + cid + "&qn=32&fnval=0&platform=html5", referer, sources.platform);
            JSONArray files = play.getJSONObject("data").optJSONArray("durl");
            if (files != null && files.length() == 1) {
                JSONObject file = files.getJSONObject(0);
                sources.add(file.optString("url"), URI.create(referer));
                JSONArray backups = file.optJSONArray("backup_url");
                if (backups != null) {
                    for (int i = 0; i < backups.length(); i++) {
                        sources.add(backups.optString(i), URI.create(referer));
                    }
                }
            }
        } catch (IOException | JSONException error) {
            if (error instanceof IOException) sources.lastError = (IOException) error;
        }
        if (sources.urls.isEmpty()) sources.page(page);
    }

    private static JSONObject jsonGet(String address, String referer, Links.Platform platform)
            throws IOException, JSONException {
        return new JSONObject(Http.page(URI.create(address), referer, platform, null).body);
    }

    private static void weibo(URI input, Sources sources) {
        String oid = weiboObject(input);
        if (oid != null) {
            weiboVideo(oid, sources);
            return;
        }
        URI finalPage = sources.page(input);
        oid = weiboObject(finalPage);
        if (oid != null) {
            weiboVideo(oid, sources);
            return;
        }
        if (sources.urls.isEmpty()) {
            Matcher post = WEIBO_POST.matcher(finalPage.getPath());
            if (!post.matches()) post = WEIBO_POST.matcher(input.getPath());
            if (post.matches()) {
                URI mobilePost = URI.create("https://m.weibo.cn/detail/" + post.group(1));
                if (!mobilePost.equals(input) && !mobilePost.equals(finalPage)) sources.page(mobilePost);
                if (sources.urls.isEmpty()) {
                    sources.page(URI.create("https://m.weibo.cn/statuses/show?id=" + post.group(1)));
                }
            }
            if (sources.weiboObject != null) weiboVideo(sources.weiboObject, sources);
        }
    }

    private static String weiboObject(URI address) {
        String path = address.getPath();
        String query = address.getQuery();
        Matcher match = WEIBO_VIDEO.matcher(path + " " + (query == null ? "" : query));
        return match.find() ? match.group() : null;
    }

    private static void weiboVideo(String oid, Sources sources) {
        String origin = "https://h5.video.weibo.com";
        String path = "/show/" + oid;
        URI referer = URI.create(origin + path);
        String form = "data=" + encode("{\"Component_Play_Playinfo\":{\"oid\":\"" + oid + "\"}}");
        try {
            Http.Page response = Http.page(URI.create(origin + "/api/component?page=" + encode(path)),
                    referer.toString(), sources.platform, form.getBytes(StandardCharsets.UTF_8));
            JSONObject video = new JSONObject(response.body).getJSONObject("data")
                    .getJSONObject("Component_Play_Playinfo");
            if (video.optBoolean("is_paid") || video.optBoolean("live")) return;
            sources.setTitle(video.optString("title"));
            JSONObject urls = video.optJSONObject("urls");
            if (urls != null) {
                java.util.Iterator<String> keys = urls.keys();
                while (keys.hasNext()) sources.add(urls.optString(keys.next()), referer);
            }
            sources.add(video.optString("stream_url"), referer);
        } catch (IOException | JSONException error) {
            if (error instanceof IOException) sources.lastError = (IOException) error;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static void collect(String body, URI page, Sources sources) {
        String normalized = body.replace("\\\"", "\"");
        switch (sources.platform) {
            case DOUYIN:
                addressLists(normalized, "download_addr|downloadAddr|play_addr|playAddr", page, sources);
                fields(normalized, "main_url|play_url|playUrl", page, sources);
                setPageTitle(normalized, "desc|itemTitle", sources);
                break;
            case KUAISHOU:
                fields(normalized, "photoUrl|videoUrl|playUrl", page, sources);
                addressLists(normalized, "mainMvUrls", page, sources);
                setPageTitle(normalized, "caption", sources);
                break;
            case WEIBO:
                fields(normalized, "stream_url_hd|stream_url|mp4_hd_url|mp4_sd_url|video_src|play_url"
                        + "|playUrl|playback_url", page, sources);
                setPageTitle(normalized, "content2|title", sources);
                Matcher object = Pattern.compile("\"object_id\"\\s*:\\s*\"(1034:\\d{8,25})\"")
                        .matcher(normalized);
                if (object.find()) sources.weiboObject = object.group(1);
                break;
            default:
                break;
        }
        Matcher tags = VIDEO_TAG.matcher(body);
        while (tags.find()) {
            String tag = tags.group();
            Map<String, String> attributes = new LinkedHashMap<>();
            Matcher matcher = ATTR.matcher(tag);
            while (matcher.find()) {
                String value = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
                attributes.put(matcher.group(1).toLowerCase(Locale.ROOT),
                        value == null ? matcher.group(4) : value);
            }
            if (tag.regionMatches(true, 0, "<meta", 0, 5)) {
                String property = attributes.getOrDefault("property", attributes.get("name"));
                if ("og:title".equalsIgnoreCase(property)) sources.setTitle(attributes.get("content"));
                if ("og:video".equalsIgnoreCase(property) || "og:video:url".equalsIgnoreCase(property)
                        || "og:video:secure_url".equalsIgnoreCase(property)) {
                    sources.add(attributes.get("content"), page);
                }
            } else {
                sources.add(attributes.get("src"), page);
            }
        }
        if (sources.title.equals(sources.platform.label + "视频")) {
            Matcher title = TITLE.matcher(body);
            if (title.find()) sources.setTitle(title.group(1));
        }
    }

    private static void fields(String body, String names, URI page, Sources sources) {
        Matcher keys = Pattern.compile("\"(?:" + names + ")\"\\s*:").matcher(body);
        while (keys.find() && sources.urls.size() < 16) {
            Matcher value = JSON_VALUE.matcher(body).region(keys.end(), body.length());
            if (value.find()) sources.add(unescape(value.group(1)), page);
        }
    }

    private static void addressLists(String body, String names, URI page, Sources sources) {
        Matcher keys = Pattern.compile("\"(?:" + names + ")\"\\s*:\\s*([\\[{])").matcher(body);
        while (keys.find() && sources.urls.size() < 16) {
            int start = keys.end() - 1;
            try {
                org.json.JSONTokener tokenizer = new org.json.JSONTokener(body.substring(start));
                Object value = tokenizer.nextValue();
                if (value instanceof JSONObject) {
                    JSONObject address = (JSONObject) value;
                    value = address.optJSONArray("url_list");
                    if (value == null) value = address.optJSONArray("urlList");
                }
                if (value instanceof JSONArray) {
                    JSONArray list = (JSONArray) value;
                    for (int i = 0; i < Math.min(8, list.length()); i++) {
                        JSONObject object = list.optJSONObject(i);
                        sources.add(object == null ? list.optString(i) : object.optString("url"), page);
                    }
                }
            } catch (JSONException ignored) {
                // Ignore malformed page metadata and continue with other declared sources.
            }
        }
    }

    private static void setPageTitle(String body, String keys, Sources sources) {
        Matcher match = Pattern.compile("\"(?:" + keys + ")\"\\s*:").matcher(body);
        if (match.find()) {
            Matcher value = JSON_VALUE.matcher(body).region(match.end(), body.length());
            if (value.find()) sources.setTitle(unescape(value.group(1)));
        }
    }

    private static String unescape(String json) {
        try {
            return new JSONArray("[\"" + json + "\"]").getString(0);
        } catch (JSONException error) {
            return json;
        }
    }

    private static String html(String text) {
        return text.replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ");
    }

    static MediaFile probe(URI url, String referer, String title, Links.Platform platform)
            throws IOException {
        try (Http.Response response = Http.open(url, referer, true, null, null)) {
            String type = response.connection.getContentType();
            if (type != null && (type.startsWith("text/") || type.contains("json"))) return null;
            byte[] prefix = Http.read(response.input, 512);
            if (prefix.length < 12) return null;
            String header = new String(prefix, 4, 8, StandardCharsets.US_ASCII);
            if (header.startsWith("ftyp")) {
                String brand = header.substring(4);
                if (brand.equals("qt  ")) {
                    return new MediaFile(response.url, referer, title, platform, "video/quicktime", ".mov");
                }
                if (brand.startsWith("M4A") || brand.equals("avif") || brand.equals("heic")) return null;
                return new MediaFile(response.url, referer, title, platform, "video/mp4", ".mp4");
            }
            if (prefix[0] == 0x1a && prefix[1] == 0x45 && (prefix[2] & 0xff) == 0xdf
                    && (prefix[3] & 0xff) == 0xa3
                    && new String(prefix, StandardCharsets.US_ASCII).contains("webm")) {
                return new MediaFile(response.url, referer, title, platform, "video/webm", ".webm");
            }
            return null;
        }
    }

    private static String directTitle(URI url) {
        String path = url.getPath();
        String name = path.substring(path.lastIndexOf('/') + 1)
                .replaceFirst("(?i)\\.(mp4|webm|mov)$", "");
        return name.isEmpty() ? "视频" : name;
    }

    static final class Sources {
        final Links.Platform platform;
        final Map<URI, String> urls = new LinkedHashMap<>();
        String title;
        String weiboObject;
        IOException lastError;

        Sources(Links.Platform platform) {
            this.platform = platform;
            title = platform.label + "视频";
        }

        URI page(URI address) {
            try {
                Http.Page page = Http.page(address, null, platform, null);
                collect(page.body, page.url, this);
                return page.url;
            } catch (IOException error) {
                lastError = error;
                return address;
            }
        }

        void add(String raw, URI page) {
            if (raw == null || raw.trim().isEmpty() || urls.size() >= 16) return;
            String value = html(raw.trim());
            if (!value.startsWith("https://") && !value.startsWith("http://")
                    && !value.startsWith("/")) return;
            try {
                URI url = Links.https(page.resolve(value).toString());
                if (url == null) return;
                String path = url.getPath().toLowerCase(Locale.ROOT);
                if (path.matches(".*\\.(?:jpe?g|png|gif|webp|avif|svg|m3u8|mpd|m4a)$")) return;
                String referer = page.getScheme() + "://" + page.getRawAuthority() + page.getRawPath();
                urls.putIfAbsent(url, referer);
            } catch (IllegalArgumentException ignored) {
                // The page supplied an invalid URL.
            }
        }

        void setTitle(String value) {
            if (value == null) return;
            String cleaned = html(value.replaceAll("<[^>]*>", "")).replaceAll("\\s+", " ").trim();
            if (!cleaned.isEmpty()) title = cleaned.length() > 100 ? cleaned.substring(0, 100) : cleaned;
        }
    }

}
