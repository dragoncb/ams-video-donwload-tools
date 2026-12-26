package cn.linkvideo.downloader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class XPostMedia {
    private static final Pattern STATUS = Pattern.compile("/status(?:es)?/(\\d{1,20})(?:/|$)");
    private static final Pattern FORMAT = Pattern.compile("(?:^|&)format=(jpe?g|png|webp|gif)(?:&|$)");

    static String postId(URI uri) {
        Matcher match = STATUS.matcher(uri.getPath());
        return match.find() ? match.group(1) : null;
    }

    static List<MediaFile> read(JSONObject post, String postId) {
        List<MediaFile> files = new ArrayList<>();
        JSONObject user = post.optJSONObject("user");
        if (!postId.equals(post.optString("id_str")) || user != null && user.optBoolean("protected")) {
            return files;
        }

        JSONArray media = post.optJSONArray("mediaDetails");
        if (media != null) {
            for (int i = 0; i < media.length() && files.size() < 4; i++) {
                JSONObject item = media.optJSONObject(i);
                if (item == null) continue;
                addAttachment(files, item, postId, false);
            }
        }
        if (files.isEmpty()) {
            JSONArray photos = post.optJSONArray("photos");
            if (photos != null) {
                for (int i = 0; i < photos.length() && files.size() < 4; i++) {
                    JSONObject photo = photos.optJSONObject(i);
                    if (photo != null) addPhoto(files, photo.optString("url"), postId);
                }
            }
            JSONObject video = post.optJSONObject("video");
            if (video != null) addVideo(files, video, postId);
        }
        return files;
    }

    static List<MediaFile> readApi(JSONObject response, String postId) {
        List<MediaFile> files = new ArrayList<>();
        JSONObject post = response.optJSONObject("data");
        JSONObject includes = response.optJSONObject("includes");
        if (post == null || !postId.equals(post.optString("id")) || includes == null) return files;
        JSONObject attachments = post.optJSONObject("attachments");
        JSONArray keys = attachments == null ? null : attachments.optJSONArray("media_keys");
        JSONArray media = includes.optJSONArray("media");
        if (keys == null || media == null) return files;
        for (int i = 0; i < keys.length() && files.size() < 4; i++) {
            String key = keys.optString(i);
            if (key.isEmpty()) continue;
            for (int j = 0; j < media.length(); j++) {
                JSONObject item = media.optJSONObject(j);
                if (item == null || !key.equals(item.optString("media_key"))) continue;
                addAttachment(files, item, postId, true);
                break;
            }
        }
        return files;
    }

    static GraphQlResult readGraphQl(JSONObject root, String postId) {
        GraphQlCollector collector = new GraphQlCollector(postId);
        collector.walk(root, 0);
        return new GraphQlResult(collector.files, collector.tweetFound, collector.hlsOnly);
    }

    static final class GraphQlResult {
        final List<MediaFile> files;
        final boolean tweetFound;
        final boolean hlsOnly;

        GraphQlResult(List<MediaFile> files, boolean tweetFound, boolean hlsOnly) {
            this.files = files;
            this.tweetFound = tweetFound;
            this.hlsOnly = hlsOnly;
        }
    }

    private static final class GraphQlCollector {
        final String postId;
        final List<MediaFile> files = new ArrayList<>();
        boolean tweetFound;
        boolean hlsOnly;

        GraphQlCollector(String postId) {
            this.postId = postId;
        }

        void walk(Object node, int depth) {
            if (node == null || depth > 24 || !files.isEmpty()) return;
            if (node instanceof JSONObject) {
                JSONObject obj = (JSONObject) node;
                if (postId.equals(obj.optString("rest_id")) || postId.equals(obj.optString("id_str"))) {
                    tweetFound = true;
                    extractFromTweet(obj);
                    if (!files.isEmpty()) return;
                }
                java.util.Iterator<String> keys = obj.keys();
                while (keys.hasNext() && files.isEmpty()) {
                    walk(obj.opt(keys.next()), depth + 1);
                }
            } else if (node instanceof JSONArray) {
                JSONArray array = (JSONArray) node;
                for (int i = 0; i < array.length() && files.isEmpty(); i++) {
                    walk(array.opt(i), depth + 1);
                }
            }
        }

        private void extractFromTweet(JSONObject tweet) {
            JSONObject legacy = tweet.optJSONObject("legacy");
            if (legacy != null) {
                extractMediaArray(mediaList(legacy), tweet.optString("rest_id", postId));
                if (files.isEmpty()) {
                    JSONObject retweeted = legacy.optJSONObject("retweeted_status_result");
                    if (retweeted != null) {
                        JSONObject result = unwrapTweet(retweeted.optJSONObject("result"));
                        if (result != null) {
                            JSONObject rtLegacy = result.optJSONObject("legacy");
                            if (rtLegacy != null) extractMediaArray(mediaList(rtLegacy), postId);
                        }
                    }
                }
            }
            if (files.isEmpty()) {
                extractMediaArray(mediaList(tweet), postId);
            }
            if (files.isEmpty()) {
                extractMediaArray(tweet.optJSONArray("mediaDetails"), postId);
            }
        }

        private JSONObject unwrapTweet(JSONObject result) {
            if (result == null) return null;
            JSONObject inner = result.optJSONObject("tweet");
            return inner != null ? inner : result;
        }

        private JSONArray mediaList(JSONObject container) {
            JSONObject extended = container.optJSONObject("extended_entities");
            if (extended != null) {
                JSONArray media = extended.optJSONArray("media");
                if (media != null && media.length() > 0) return media;
            }
            JSONObject entities = container.optJSONObject("entities");
            return entities == null ? null : entities.optJSONArray("media");
        }

        private void extractMediaArray(JSONArray media, String id) {
            if (media == null) return;
            for (int i = 0; i < media.length() && files.size() < 4; i++) {
                JSONObject item = media.optJSONObject(i);
                if (item == null) continue;
                int before = files.size();
                addAttachment(files, item, id, false);
                if (files.size() == before) {
                    String type = item.optString("type");
                    if ("video".equals(type) || "animated_gif".equals(type)) {
                        JSONObject info = item.optJSONObject("video_info");
                        if (hasHlsVariant(info)) hlsOnly = true;
                    }
                }
            }
        }

        private boolean hasHlsVariant(JSONObject video) {
            if (video == null) return false;
            JSONArray variants = video.optJSONArray("variants");
            if (variants == null) return false;
            for (int i = 0; i < variants.length(); i++) {
                JSONObject variant = variants.optJSONObject(i);
                if (variant == null) continue;
                String contentType = variant.optString("content_type");
                String url = variant.optString("url", variant.optString("src"));
                if (contentType.contains("mpegURL") || url.contains(".m3u8")) return true;
            }
            return false;
        }
    }

    private static void addAttachment(List<MediaFile> files, JSONObject item, String postId, boolean api) {
        String type = item.optString("type");
        if ("photo".equals(type)) addPhoto(files, item.optString(api ? "url" : "media_url_https"), postId);
        if ("video".equals(type) || "animated_gif".equals(type)) {
            addVideo(files, api ? item : item.optJSONObject("video_info"), postId);
        }
    }

    static List<MediaFile> fromPageImages(JSONArray images, String postId) {
        List<MediaFile> files = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < images.length() && files.size() < 4; i++) {
            String url = images.optString(i);
            if (seen.add(url.split("\\?", 2)[0])) addPhoto(files, url, postId);
        }
        return files;
    }

    private static void addPhoto(List<MediaFile> files, String raw, String id) {
        URI uri = Links.https(raw);
        if (uri == null || !"pbs.twimg.com".equalsIgnoreCase(uri.getHost())
                || !uri.getPath().startsWith("/media/")) return;
        String path = uri.getPath().toLowerCase(Locale.ROOT);
        String format = path.substring(path.lastIndexOf('.') + 1);
        String query = uri.getRawQuery();
        if (query != null) {
            Matcher matcher = FORMAT.matcher(query.toLowerCase(Locale.ROOT));
            if (matcher.find()) format = matcher.group(1);
        }
        if ("jpg".equals(format) || "jpeg".equals(format)) {
            files.add(file(uri, "图片", id, files.size(), "image/jpeg", ".jpg"));
        } else if ("png".equals(format) || "webp".equals(format) || "gif".equals(format)) {
            files.add(file(uri, "图片", id, files.size(), "image/" + format, "." + format));
        }
    }

    private static void addVideo(List<MediaFile> files, JSONObject video, String id) {
        if (video == null || files.size() >= 4) return;
        JSONArray versions = video.optJSONArray("variants");
        if (versions == null) return;
        URI best = null;
        int bestBitrate = -1;
        for (int i = 0; i < versions.length(); i++) {
            JSONObject variant = versions.optJSONObject(i);
            if (variant == null) continue;
            URI uri = Links.https(variant.optString("url", variant.optString("src")));
            if (uri == null || !"video.twimg.com".equalsIgnoreCase(uri.getHost())
                    || !uri.getPath().toLowerCase(Locale.ROOT).endsWith(".mp4")) continue;
            int bitrate = variant.optInt("bit_rate", variant.optInt("bitrate", 0));
            if (best == null || bitrate > bestBitrate) {
                bestBitrate = bitrate;
                best = uri;
            }
        }
        if (best != null) files.add(file(best, "视频", id, files.size(), "video/mp4", ".mp4"));
    }

    private static MediaFile file(URI uri, String kind, String id, int index, String mime, String extension) {
        return new MediaFile(uri, null, "X " + kind + " " + id + " (" + (index + 1) + ")",
                Links.Platform.X, mime, extension);
    }
}
