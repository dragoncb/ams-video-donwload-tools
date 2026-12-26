package cn.linkvideo.downloader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class VideoPreviews {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService READER = Executors.newSingleThreadExecutor();
    private static final LruCache<Uri, Preview> CACHE = new LruCache<>(20);
    private static final Map<Uri, List<Target>> pending = new HashMap<>();

    static void display(Context context, Uri uri, ImageView image, TextView duration) {
        if (uri == null) return;
        Preview cached = CACHE.get(uri);
        Target target = new Target(image, duration);
        if (cached != null) {
            target.display(cached);
            return;
        }
        List<Target> waiting = pending.get(uri);
        if (waiting != null) {
            waiting.add(target);
            return;
        }
        List<Target> newTargets = new ArrayList<>();
        newTargets.add(target);
        pending.put(uri, newTargets);
        Context app = context.getApplicationContext();
        READER.execute(() -> {
            Preview preview = duration == null ? new Preview(readPhoto(app, uri, 680), 0) : read(app, uri);
            MAIN.post(() -> {
                CACHE.put(uri, preview);
                List<Target> targets = pending.remove(uri);
                if (targets != null) {
                    for (Target view : targets) view.display(preview);
                }
            });
        });
    }

    static void displayPhoto(Context context, Uri uri, ImageView image) {
        WeakReference<ImageView> target = new WeakReference<>(image);
        Context app = context.getApplicationContext();
        READER.execute(() -> {
            Bitmap photo = readPhoto(app, uri, 1650);
            MAIN.post(() -> {
                ImageView view = target.get();
                if (view != null && photo != null) view.setImageBitmap(photo);
            });
        });
    }

    private static Bitmap readPhoto(Context context, Uri uri, int maxSide) {
        try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(), uri),
                    (decoder, info, source) -> {
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        float scale = Math.min(1f, (float) maxSide / Math.max(width, height));
                        decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                                Math.max(1, Math.round(height * scale)));
                    });
        } catch (java.io.IOException | RuntimeException failure) {
            return null;
        }
    }
    private static Preview read(Context context, Uri uri) {
        try (MediaMetadataRetriever video = new MediaMetadataRetriever()) {
            video.setDataSource(context, uri);
            String length = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long milliseconds = length == null ? 0 : Long.parseLong(length);
            long frameMicros = Math.min(milliseconds / 8, 1800) * 1000;
            Bitmap frame = video.getScaledFrameAtTime(frameMicros,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 540, 540);
            return new Preview(frame, milliseconds);
        } catch (Exception failure) {
            return new Preview(null, 0);
        }
    }

    private static final class Preview {
        final Bitmap frame;
        final long milliseconds;

        Preview(Bitmap frame, long milliseconds) {
            this.frame = frame;
            this.milliseconds = milliseconds;
        }
    }

    private static final class Target {
        final WeakReference<ImageView> image;
        final WeakReference<TextView> duration;

        Target(ImageView image, TextView duration) {
            this.image = new WeakReference<>(image);
            this.duration = new WeakReference<>(duration);
        }

        void display(Preview preview) {
            ImageView poster = image.get();
            if (poster != null && preview.frame != null) poster.setImageBitmap(preview.frame);
            TextView time = duration.get();
            if (time != null && preview.milliseconds > 0) {
                long seconds = preview.milliseconds / 1000;
                time.setText(seconds < 3600
                        ? String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
                        : String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60,
                                seconds % 60));
                time.setVisibility(android.view.View.VISIBLE);
            }
        }
    }
}
