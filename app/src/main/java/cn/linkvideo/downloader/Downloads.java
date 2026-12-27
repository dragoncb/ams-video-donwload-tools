package cn.linkvideo.downloader;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Downloads {
    private static final ExecutorService RESOLVER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Downloads instance;

    final DownloadManager manager;
    final List<Message> messages = new ArrayList<>();
    private final Context context;
    private final SharedPreferences history;
    boolean resolving;
    Runnable changed;

    static Downloads get(Context context) {
        if (instance == null) instance = new Downloads(context.getApplicationContext());
        return instance;
    }

    private Downloads(Context context) {
        this.context = context;
        manager = context.getSystemService(DownloadManager.class);
        history = context.getSharedPreferences("conversation", Context.MODE_PRIVATE);
        restore();
    }

    boolean send(String text) {
        if (resolving || text.trim().isEmpty()) return false;
        Message message = new Message(text.trim(), 0, "");
        messages.add(message);
        if (messages.size() > 30) messages.remove(0);
        URI link = Links.fromShare(message.text);
        if (link == null) {
            message.reply = "这条消息里没有可识别的网址。请发一个作品分享链接。";
            save();
            notifyChanged();
            return true;
        }
        resolving = true;
        save();
        notifyChanged();
        RESOLVER.execute(() -> {
            List<Long> ids = new ArrayList<>();
            String reply = "";
            try {
                List<MediaFile> files;
                Links.Platform platform = Links.platform(link);
                if (platform == Links.Platform.X) {
                    files = resolveX(link);
                } else if (platform == Links.Platform.WEIBO) {
                    files = WeiboResolver.resolve(context, link);
                } else if (platform == Links.Platform.XIAOHONGSHU) {
                    files = XhsResolver.resolve(context, link);
                } else {
                    files = Collections.singletonList(VideoResolver.resolve(link));
                }
                for (MediaFile file : files) ids.add(enqueue(file));
            } catch (IOException failure) {
                String detail = failure.getMessage();
                if (detail == null || !detail.matches("(?s).*[\\u3400-\\u9fff].*")) {
                    detail = "连接失败，请检查网络后重试。";
                }
                reply = detail;
            } catch (RuntimeException failure) {
                reply = "无法开始下载，请检查下载目录和可用空间。";
            }
            String result = reply.isEmpty() || ids.isEmpty() ? reply : "部分文件未能加入下载。" + reply;
            MAIN.post(() -> finish(message, ids, result));
        });
        return true;
    }

    private List<MediaFile> resolveX(URI link) throws IOException {
        String id = XEmbedResolver.resolvePostId(link);
        XWebSession.ensureRestored(context);
        if (XWebSession.loggedIn()) {
            try {
                return XWebResolver.resolve(context, id);
            } catch (IOException webFailure) {
                if (Thread.currentThread().isInterrupted()) throw webFailure;
                try {
                    return XEmbedResolver.resolve(context, id);
                } catch (IOException ignored) {
                    throw webFailure;
                }
            }
        }
        try {
            return XEmbedResolver.resolve(context, id);
        } catch (IOException publicFailure) {
            if (Thread.currentThread().isInterrupted()) throw publicFailure;
            throw new IOException(publicFailure.getMessage() + "\n敏感或需要登录的帖子，请先点右上角「X 账号」登录后再试。");
        }
    }

    private long enqueue(MediaFile file) throws IOException {
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(file.url.toString()));
        request.setTitle(file.title);
        request.setDescription(file.platform.label);
        request.setMimeType(file.mime);
        request.addRequestHeader("User-Agent", Http.USER_AGENT);
        request.addRequestHeader("Accept-Encoding", "identity");
        if (file.referer != null) request.addRequestHeader("Referer", file.referer);
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                "视频下载/" + fileName(file));
        long id = manager.enqueue(request);
        if (id < 0) throw new IOException("系统未能创建下载任务");
        return id;
    }

    private String fileName(MediaFile file) {
        String title = file.title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                .replaceFirst("^\\.+", "").trim();
        int length = Math.min(60, title.codePointCount(0, title.length()));
        title = title.substring(0, title.offsetByCodePoints(0, length));
        if (title.isEmpty()) title = file.mime.startsWith("image/") ? "图片" : "视频";
        return title + "_" + UUID.randomUUID().toString().substring(0, 8) + file.extension;
    }

    private void finish(Message message, List<Long> ids, String reply) {
        resolving = false;
        message.downloadIds.addAll(ids);
        message.reply = reply;
        save();
        notifyChanged();
    }

    void cancel(Message message, long id) {
        List<Job> current = jobs(new DownloadManager.Query().setFilterById(id), 1);
        if (!current.isEmpty() && !current.get(0).active()) {
            notifyChanged();
            return;
        }
        manager.remove(id);
        message.downloadIds.remove(Long.valueOf(id));
        message.reply = message.downloadIds.isEmpty() ? "已取消下载。" : "已取消其中的下载任务。";
        save();
        notifyChanged();
    }

    private void restore() {
        String saved = history.getString("messages", null);
        if (saved == null) {
            for (Job job : jobs(new DownloadManager.Query(), 30)) {
                messages.add(0, new Message("", job.id, ""));
            }
            save();
            return;
        }
        try {
            JSONArray rows = new JSONArray(saved);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String reply = row.optString("reply");
                Message message = new Message(row.optString("text"), row.optLong("downloadId"), reply);
                JSONArray ids = row.optJSONArray("downloadIds");
                if (ids != null) {
                    for (int j = 0; j < ids.length(); j++) {
                        long id = ids.optLong(j);
                        if (id > 0) message.downloadIds.add(id);
                    }
                }
                if (message.downloadIds.isEmpty() && reply.isEmpty()) {
                    message.reply = "上次解析已中断，可以重新发送。";
                }
                messages.add(message);
            }
        } catch (JSONException ignored) {
            // Open an empty conversation if saved data is unreadable.
        }
    }

    private void save() {
        JSONArray rows = new JSONArray();
        try {
            for (Message message : messages) {
                rows.put(new JSONObject().put("text", message.text)
                        .put("downloadIds", new JSONArray(message.downloadIds)).put("reply", message.reply));
            }
            history.edit().putString("messages", rows.toString()).apply();
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private void notifyChanged() {
        if (changed != null) changed.run();
    }

    List<Job> conversationJobs() {
        long[] ids = messages.stream().flatMap(message -> message.downloadIds.stream())
                .mapToLong(Long::longValue).toArray();
        return ids.length == 0 ? Collections.emptyList()
                : jobs(new DownloadManager.Query().setFilterById(ids), ids.length);
    }

    private List<Job> jobs(DownloadManager.Query query, int limit) {
        List<Job> jobs = new ArrayList<>();
        try (Cursor cursor = manager.query(query)) {
            if (cursor == null) return jobs;
            while (jobs.size() < limit && cursor.moveToNext()) {
                jobs.add(new Job(
                        cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),
                        cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)),
                        cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION)),
                        cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)),
                        cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                        cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))));
            }
        }
        return jobs;
    }

    static final class Message {
        final String text;
        final List<Long> downloadIds = new ArrayList<>();
        String reply;

        Message(String text, long downloadId, String reply) {
            this.text = text;
            if (downloadId > 0) downloadIds.add(downloadId);
            this.reply = reply;
        }
    }

    static final class Job {
        final long id;
        final String title;
        final String platform;
        final String mime;
        final int status;
        final int reason;
        final long bytes;
        final long total;

        Job(long id, String title, String platform, String mime, int status, int reason, long bytes, long total) {
            this.id = id;
            this.title = title;
            this.platform = platform;
            this.mime = mime;
            this.status = status;
            this.reason = reason;
            this.bytes = bytes;
            this.total = total;
        }

        boolean image() {
            return mime != null && mime.startsWith("image/");
        }

        boolean active() {
            return status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_RUNNING
                    || status == DownloadManager.STATUS_PAUSED;
        }

        int percent() {
            return total > 0 ? (int) Math.min(100, 100.0 * bytes / total) : 0;
        }

        String state() {
            switch (status) {
                case DownloadManager.STATUS_SUCCESSFUL:
                    return "已保存";
                case DownloadManager.STATUS_PENDING:
                    return "等待下载";
                case DownloadManager.STATUS_RUNNING:
                    return total > 0 ? "下载中 " + percent() + "%" : "下载中";
                case DownloadManager.STATUS_PAUSED:
                    return reason == DownloadManager.PAUSED_WAITING_TO_RETRY ? "等待自动重试" : "等待网络";
                case DownloadManager.STATUS_FAILED:
                    if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) return "空间不足";
                    if (reason == 401 || reason == 403 || reason == 404) return "地址已失效，请重新解析";
                    return "下载失败，请重新解析";
                default:
                    return "状态未知";
            }
        }
    }
}
