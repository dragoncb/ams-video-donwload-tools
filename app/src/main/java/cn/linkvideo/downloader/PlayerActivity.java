package cn.linkvideo.downloader;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.util.Locale;

public final class PlayerActivity extends Activity {
    private static final int PANEL = 0xff12101d;
    private static final int ACCENT = 0xffb3a4ff;
    private static final int SEEK_STEP = 5000;
    private static final String DOWNLOAD_ID = "downloadId";
    private static final String TITLE = "title";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::updateProgress;
    private final Runnable hideControls = () -> setControlsVisible(false);
    private final Runnable hideSkip = () -> this.skip.setVisibility(View.GONE);
    private FrameLayout root;
    private FrameLayout stage;
    private LinearLayout header;
    private LinearLayout controls;
    private VideoView video;
    private ImageView centerPlay;
    private ImageView play;
    private ImageView fullscreenButton;
    private SeekBar timeline;
    private TextView currentTime;
    private TextView totalTime;
    private TextView status;
    private TextView skip;
    private Uri uri;
    private String mime;
    private MediaPlayer player;
    private boolean resumed;
    private boolean wantsPlayback = true;
    private boolean fullscreen;
    private boolean tracking;
    private boolean ended;
    private int savedPosition;
    private int duration;
    private int regularOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private int requestedPosition;
    private long showRequestedUntil;

    static Intent intent(Activity source, long id, String title) {
        return new Intent(source, PlayerActivity.class).putExtra(DOWNLOAD_ID, id).putExtra(TITLE, title);
    }

    static void openInAnotherApp(Activity source, Uri uri, String mime) {
        if (uri == null) {
            Toast.makeText(source, "找不到文件，可能已被移走或删除", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime == null ? "video/*" : mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            source.startActivity(Intent.createChooser(view, "用其他应用打开"));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(source, "手机上找不到可打开此文件的应用", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        long id = getIntent().getLongExtra(DOWNLOAD_ID, -1);
        DownloadManager downloads = getSystemService(DownloadManager.class);
        uri = downloads.getUriForDownloadedFile(id);
        mime = downloads.getMimeTypeForDownloadedFile(id);
        if (state != null) {
            savedPosition = state.getInt("position");
            wantsPlayback = state.getBoolean("wantsPlayback");
            fullscreen = state.getBoolean("fullscreen");
            ended = state.getBoolean("ended");
            regularOrientation = state.getInt("regularOrientation",
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
        buildScreen(getIntent().getStringExtra(TITLE));
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        if (fullscreen) applyFullscreen();
        if (uri == null) showError("找不到视频文件，可能已被移走或删除");
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (uri != null) {
            status.setText("正在打开视频…");
            status.setVisibility(View.VISIBLE);
            video.setVideoURI(uri);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (player != null && wantsPlayback) video.start();
        updatePlaybackUi();
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (player != null && video.isPlaying()) video.pause();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }

    @Override
    protected void onStop() {
        savedPosition = position();
        handler.removeCallbacksAndMessages(null);
        player = null;
        timeline.setEnabled(false);
        video.stopPlayback();
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("position", position());
        state.putBoolean("wantsPlayback", wantsPlayback);
        state.putBoolean("fullscreen", fullscreen);
        state.putBoolean("ended", ended);
        state.putInt("regularOrientation", regularOrientation);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (fullscreen) {
            fullscreen = false;
            applyFullscreen();
        } else {
            finish();
        }
    }

    private void buildScreen(String title) {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.BLACK);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                int types = WindowInsets.Type.displayCutout();
                if (!fullscreen) types |= WindowInsets.Type.systemBars();
                android.graphics.Insets safe = insets.getInsets(types);
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        setContentView(root);

        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        video = new VideoView(this);
        video.setOnPreparedListener(this::prepared);
        video.setOnCompletionListener(ignored -> {
            ended = true;
            wantsPlayback = false;
            showRequestedUntil = 0;
            setControlsVisible(true);
            updatePlaybackUi();
        });
        video.setOnErrorListener((media, what, extra) -> {
            showError("软件内无法播放此文件，可以试试其他应用");
            return true;
        });
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        addGestures();

        centerPlay = iconButton(ChatIcon.Shape.PLAY, "播放", 22);
        centerPlay.setBackground(background(0xb9372f51, 29));
        centerPlay.setOnClickListener(view -> togglePlayback());
        centerPlay.setVisibility(View.GONE);
        stage.addView(centerPlay, new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER));

        status = label("", 15, Color.WHITE);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(20), dp(10), dp(20), dp(10));
        stage.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        skip = label("", 16, Color.WHITE);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(dp(13), dp(9), dp(13), dp(9));
        skip.setBackground(background(0xc1282044, 12));
        skip.setVisibility(View.GONE);
        stage.addView(skip, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL));

        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(5), dp(4), dp(8), dp(4));
        ImageView back = iconButton(ChatIcon.Shape.BACK, "返回", 22);
        back.setOnClickListener(view -> goBack());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = label(TextUtils.isEmpty(title) ? "视频播放" : title, 16, Color.WHITE);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        Button external = new Button(this);
        external.setText("其他应用");
        external.setTextColor(ACCENT);
        external.setTextSize(13);
        external.setPadding(dp(10), 0, dp(10), 0);
        external.setBackgroundColor(Color.TRANSPARENT);
        external.setOnClickListener(view -> {
            if (player != null && wantsPlayback) togglePlayback();
            openInAnotherApp(this, uri, mime);
        });
        header.addView(external, new LinearLayout.LayoutParams(-2, dp(48)));
        root.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(9), dp(6), dp(9), dp(8));
        timeline = new SeekBar(this);
        timeline.setContentDescription("播放进度");
        timeline.setProgressTintList(ColorStateList.valueOf(ACCENT));
        timeline.setThumbTintList(ColorStateList.valueOf(ACCENT));
        timeline.setProgressBackgroundTintList(ColorStateList.valueOf(0xff676177));
        timeline.setEnabled(false);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                tracking = true;
                handler.removeCallbacks(hideControls);
            }

            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    currentTime.setText(time(progress));
                    if (!tracking) seek(progress);
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                tracking = false;
                seek(bar.getProgress());
                scheduleHide();
            }
        });
        controls.addView(timeline, new LinearLayout.LayoutParams(-1, dp(36)));

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        play = iconButton(ChatIcon.Shape.PLAY, "播放", 21);
        play.setOnClickListener(view -> togglePlayback());
        actions.addView(play, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout times = new LinearLayout(this);
        times.setGravity(Gravity.CENTER_VERTICAL);
        currentTime = label("0:00", 13, Color.WHITE);
        totalTime = label(" / 0:00", 13, 0xffbcb8cd);
        times.addView(currentTime);
        times.addView(totalTime);
        actions.addView(times, new LinearLayout.LayoutParams(0, -2, 1f));
        fullscreenButton = iconButton(ChatIcon.Shape.FULLSCREEN, "全屏", 22);
        fullscreenButton.setOnClickListener(view -> {
            if (!fullscreen) {
                regularOrientation = getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE
                        ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            }
            fullscreen = !fullscreen;
            applyFullscreen();
        });
        actions.addView(fullscreenButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        controls.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        root.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        header.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sizeStage());
        controls.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sizeStage());
        updatePanelColors();
    }

    private void addGestures() {
        View gestures = new View(this);
        gestures.setContentDescription("播放画面");
        gestures.setOnClickListener(view -> togglePlayback());
        GestureDetector detector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent event) {
                float part = event.getX() / Math.max(1, gestures.getWidth());
                if (part >= 1f / 3f && part <= 2f / 3f) gestures.performClick();
                else setControlsVisible(header.getVisibility() != View.VISIBLE);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent event) {
                float part = event.getX() / Math.max(1, gestures.getWidth());
                if (part < 1f / 3f) skipBy(-SEEK_STEP);
                else if (part > 2f / 3f) skipBy(SEEK_STEP);
                else gestures.performClick();
                return true;
            }
        });
        gestures.setOnTouchListener((view, event) -> detector.onTouchEvent(event));
        stage.addView(gestures, new FrameLayout.LayoutParams(-1, -1));
    }

    private void prepared(MediaPlayer media) {
        player = media;
        duration = Math.max(0, video.getDuration());
        timeline.setMax(duration);
        timeline.setEnabled(duration > 0);
        totalTime.setText(" / " + time(duration));
        status.setVisibility(View.GONE);
        if (savedPosition > 0) seek(savedPosition);
        if (wantsPlayback && resumed) video.start();
        updatePlaybackUi();
    }

    private int position() {
        if (ended) return duration > 0 ? duration : savedPosition;
        if (player == null) return savedPosition;
        return SystemClock.uptimeMillis() < showRequestedUntil ? requestedPosition : video.getCurrentPosition();
    }

    private void seek(int milliseconds) {
        if (player == null || duration <= 0) return;
        requestedPosition = Math.max(0, Math.min(duration, milliseconds));
        ended = requestedPosition == duration && !wantsPlayback;
        showRequestedUntil = SystemClock.uptimeMillis() + 650;
        player.seekTo(requestedPosition, MediaPlayer.SEEK_CLOSEST);
        updateProgress();
    }

    private void skipBy(int milliseconds) {
        if (player == null || duration == 0) return;
        seek(position() + milliseconds);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) skip.getLayoutParams();
        params.gravity = Gravity.CENTER_VERTICAL | (milliseconds < 0 ? Gravity.START : Gravity.END);
        params.setMarginStart(dp(22));
        params.setMarginEnd(dp(22));
        skip.setLayoutParams(params);
        skip.setText(milliseconds < 0 ? "−5 秒" : "+5 秒");
        skip.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideSkip);
        handler.postDelayed(hideSkip, 750);
        setControlsVisible(true);
    }

    private void togglePlayback() {
        if (player == null) return;
        if (wantsPlayback) {
            wantsPlayback = false;
            video.pause();
        } else {
            wantsPlayback = true;
            if (ended || position() >= duration && duration > 0) seek(0);
            video.start();
        }
        setControlsVisible(true);
        updatePlaybackUi();
    }

    private void showError(String message) {
        player = null;
        wantsPlayback = false;
        timeline.setEnabled(false);
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        setControlsVisible(true);
        updatePlaybackUi();
    }

    private void updatePlaybackUi() {
        boolean playing = player != null && wantsPlayback;
        play.setImageDrawable(new ChatIcon(playing ? ChatIcon.Shape.PAUSE : ChatIcon.Shape.PLAY, Color.WHITE));
        play.setContentDescription(playing ? "暂停" : "播放");
        play.setEnabled(player != null);
        centerPlay.setVisibility(player != null && !playing ? View.VISIBLE : View.GONE);
        if (playing && resumed) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateProgress();
        scheduleHide();
    }

    private void updateProgress() {
        handler.removeCallbacks(tick);
        if (!tracking) {
            int position = position();
            timeline.setProgress(position);
            currentTime.setText(time(position));
        }
        if (resumed && player != null && (wantsPlayback || SystemClock.uptimeMillis() < showRequestedUntil)) {
            handler.postDelayed(tick, 200);
        }
    }

    private void applyFullscreen() {
        setRequestedOrientation(fullscreen ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : regularOrientation);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (fullscreen) bars.hide(WindowInsets.Type.systemBars());
                else bars.show(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(fullscreen
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    : 0);
        }
        fullscreenButton.setImageDrawable(new ChatIcon(fullscreen
                ? ChatIcon.Shape.EXIT_FULLSCREEN : ChatIcon.Shape.FULLSCREEN, Color.WHITE));
        fullscreenButton.setContentDescription(fullscreen ? "退出全屏" : "全屏");
        updatePanelColors();
        setControlsVisible(true);
        root.requestApplyInsets();
    }

    private void updatePanelColors() {
        header.setBackgroundColor(fullscreen ? 0xb212101d : PANEL);
        controls.setBackgroundColor(fullscreen ? 0xb212101d : PANEL);
        sizeStage();
    }

    private void sizeStage() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) stage.getLayoutParams();
        int top = fullscreen ? 0 : header.getHeight();
        int bottom = fullscreen ? 0 : controls.getHeight();
        if (params.topMargin != top || params.bottomMargin != bottom) {
            params.topMargin = top;
            params.bottomMargin = bottom;
            stage.setLayoutParams(params);
        }
    }

    private void setControlsVisible(boolean visible) {
        int visibility = visible || !fullscreen || !wantsPlayback ? View.VISIBLE : View.INVISIBLE;
        header.setVisibility(visibility);
        controls.setVisibility(visibility);
        scheduleHide();
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideControls);
        if (fullscreen && wantsPlayback && player != null && !tracking && header.getVisibility() == View.VISIBLE) {
            handler.postDelayed(hideControls, 3500);
        }
    }

    private ImageView iconButton(ChatIcon.Shape shape, String description, int iconSize) {
        ImageView button = new ImageView(this);
        int padding = dp((48 - iconSize) / 2);
        button.setImageDrawable(new ChatIcon(shape, Color.WHITE));
        button.setPadding(padding, padding, padding, padding);
        button.setContentDescription(description);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return button;
    }

    private TextView label(String text, int size, int color) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private String time(int milliseconds) {
        int seconds = Math.max(0, milliseconds) / 1000;
        return seconds < 3600 ? String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
