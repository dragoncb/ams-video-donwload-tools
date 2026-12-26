package cn.linkvideo.downloader;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class PhotoViewerActivity extends Activity {
    private static final int CANVAS = 0xff0e0c18;
    private static final int ACCENT = 0xffb3a4ff;
    private static final String EXTRA_IDS = "ids";
    private static final String EXTRA_TITLES = "titles";
    private static final String EXTRA_INDEX = "index";

    private Downloads downloads;
    private long[] ids;
    private String[] titles;
    private int currentIndex;
    private boolean chromeVisible = true;

    private SnapPager pager;
    private LinearLayout pagesRow;
    private ZoomImageView[] photoViews;
    private boolean[] photoLoaded;

    private LinearLayout topBar;
    private TextView counterLabel;
    private TextView titleLabel;

    private FrameLayout bottomBar;
    private HorizontalScrollView thumbScroll;
    private FrameLayout[] thumbFrames;
    private int pageWidth;

    static Intent intent(Activity source, long[] ids, String[] titles, int index) {
        return new Intent(source, PhotoViewerActivity.class)
                .putExtra(EXTRA_IDS, ids)
                .putExtra(EXTRA_TITLES, titles)
                .putExtra(EXTRA_INDEX, index);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        downloads = Downloads.get(this);
        ids = getIntent().getLongArrayExtra(EXTRA_IDS);
        titles = getIntent().getStringArrayExtra(EXTRA_TITLES);
        if (ids == null || ids.length == 0) {
            finish();
            return;
        }
        if (titles == null || titles.length != ids.length) {
            titles = new String[ids.length];
            for (int i = 0; i < ids.length; i++) titles[i] = "图片 " + (i + 1);
        }
        int requested = saved != null ? saved.getInt(EXTRA_INDEX, 0)
                : getIntent().getIntExtra(EXTRA_INDEX, 0);
        currentIndex = Math.max(0, Math.min(ids.length - 1, requested));

        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(CANVAS);

        pager = new SnapPager(this);
        pagesRow = new LinearLayout(this);
        pagesRow.setOrientation(LinearLayout.HORIZONTAL);
        photoViews = new ZoomImageView[ids.length];
        photoLoaded = new boolean[ids.length];
        pageWidth = getResources().getDisplayMetrics().widthPixels;

        for (int i = 0; i < ids.length; i++) {
            ZoomImageView photo = new ZoomImageView(this);
            photo.setContentDescription(titles[i]);
            photo.setOnSingleTapListener(this::toggleChrome);
            photoViews[i] = photo;
            pagesRow.addView(photo, new LinearLayout.LayoutParams(pageWidth, -1));
        }
        pager.addView(pagesRow, new FrameLayout.LayoutParams(-2, -1));
        pager.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = r - l;
            if (width > 0 && width != pageWidth) {
                pageWidth = width;
                for (ZoomImageView photo : photoViews) {
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) photo.getLayoutParams();
                    lp.width = pageWidth;
                    photo.setLayoutParams(lp);
                }
                pager.post(() -> pager.scrollTo(currentIndex * pageWidth, 0));
            }
        });
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        // Top overlay bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0xd80e0c18, 0x000e0c18}));
        topBar.setPadding(dp(8), dp(8), dp(8), dp(14));

        Button back = overlayButton("返回");
        back.setOnClickListener(v -> finish());
        topBar.addView(back, new LinearLayout.LayoutParams(-2, dp(44)));

        LinearLayout centerInfo = new LinearLayout(this);
        centerInfo.setOrientation(LinearLayout.VERTICAL);
        centerInfo.setGravity(Gravity.CENTER_HORIZONTAL);
        counterLabel = new TextView(this);
        counterLabel.setTextColor(Color.WHITE);
        counterLabel.setTextSize(15);
        counterLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        centerInfo.addView(counterLabel, new LinearLayout.LayoutParams(-2, -2));

        titleLabel = new TextView(this);
        titleLabel.setTextColor(0xccffffff);
        titleLabel.setTextSize(12);
        titleLabel.setSingleLine(true);
        titleLabel.setEllipsize(TextUtils.TruncateAt.END);
        centerInfo.addView(titleLabel, new LinearLayout.LayoutParams(-2, -2));
        topBar.addView(centerInfo, new LinearLayout.LayoutParams(0, -2, 1f));

        Button open = overlayButton("其他应用");
        open.setOnClickListener(v -> openCurrent());
        topBar.addView(open, new LinearLayout.LayoutParams(-2, dp(44)));

        Button share = overlayButton("分享");
        share.setOnClickListener(v -> shareCurrent());
        topBar.addView(share, new LinearLayout.LayoutParams(-2, dp(44)));

        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom thumbnail strip
        bottomBar = new FrameLayout(this);
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[] {0xe00e0c18, 0x000e0c18}));
        bottomBar.setPadding(0, dp(16), 0, dp(12));

        thumbScroll = new HorizontalScrollView(this);
        thumbScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout thumbRow = new LinearLayout(this);
        thumbRow.setOrientation(LinearLayout.HORIZONTAL);
        thumbRow.setGravity(Gravity.CENTER_VERTICAL);
        thumbRow.setPadding(dp(14), dp(4), dp(14), dp(4));

        thumbFrames = new FrameLayout[ids.length];
        int thumbSize = dp(54);
        for (int i = 0; i < ids.length; i++) {
            final int index = i;
            FrameLayout cell = new FrameLayout(this);
            cell.setPadding(dp(2), dp(2), dp(2), dp(2));
            cell.setClipToOutline(true);
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(0xff252038);
            Uri uri = downloads.manager.getUriForDownloadedFile(ids[i]);
            VideoPreviews.display(this, uri, thumb, null);
            cell.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
            cell.setOnClickListener(v -> goToPage(index, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(thumbSize, thumbSize);
            if (i > 0) lp.setMarginStart(dp(8));
            thumbRow.addView(cell, lp);
            thumbFrames[i] = cell;
        }
        thumbScroll.addView(thumbRow, new FrameLayout.LayoutParams(-2, -2));
        bottomBar.addView(thumbScroll, new FrameLayout.LayoutParams(-1, -2));
        if (ids.length <= 1) bottomBar.setVisibility(View.GONE);
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                topBar.setPadding(dp(8) + bars.left, dp(8) + bars.top, dp(8) + bars.right, dp(14));
                bottomBar.setPadding(bars.left, dp(16), bars.right, dp(12) + bars.bottom);
            }
            return insets;
        });

        setContentView(root);
        selectPage(currentIndex);
        pager.post(() -> {
            pager.scrollTo(currentIndex * pageWidth, 0);
            centerThumb(currentIndex, false);
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt(EXTRA_INDEX, currentIndex);
        super.onSaveInstanceState(state);
    }

    private void goToPage(int index, boolean smooth) {
        int clamped = Math.max(0, Math.min(ids.length - 1, index));
        if (clamped != currentIndex) photoViews[currentIndex].resetZoom();
        int targetX = clamped * pageWidth;
        if (smooth) pager.smoothScrollTo(targetX, 0);
        else pager.scrollTo(targetX, 0);
        selectPage(clamped);
    }

    private void selectPage(int index) {
        int clamped = Math.max(0, Math.min(ids.length - 1, index));
        if (clamped != currentIndex) photoViews[currentIndex].resetZoom();
        currentIndex = clamped;

        counterLabel.setText(ids.length > 1 ? (currentIndex + 1) + " / " + ids.length : "图片预览");
        titleLabel.setText(titles[currentIndex]);
        ensureLoaded(currentIndex);
        if (currentIndex > 0) ensureLoaded(currentIndex - 1);
        if (currentIndex + 1 < ids.length) ensureLoaded(currentIndex + 1);

        for (int i = 0; i < thumbFrames.length; i++) {
            boolean active = i == currentIndex;
            GradientDrawable border = new GradientDrawable();
            border.setCornerRadius(dp(8));
            border.setColor(0xff252038);
            border.setStroke(dp(active ? 2 : 1), active ? ACCENT : 0x33ffffff);
            thumbFrames[i].setBackground(border);
            thumbFrames[i].setAlpha(active ? 1f : 0.55f);
        }
        centerThumb(currentIndex, true);
    }

    private void ensureLoaded(int index) {
        if (photoLoaded[index]) return;
        photoLoaded[index] = true;
        Uri uri = downloads.manager.getUriForDownloadedFile(ids[index]);
        if (uri != null) VideoPreviews.displayPhoto(this, uri, photoViews[index]);
    }

    private void centerThumb(int index, boolean smooth) {
        if (ids.length <= 1 || thumbFrames[index] == null) return;
        thumbScroll.post(() -> {
            View cell = thumbFrames[index];
            int scrollX = cell.getLeft() - (thumbScroll.getWidth() - cell.getWidth()) / 2;
            int clamped = Math.max(0, scrollX);
            if (smooth) thumbScroll.smoothScrollTo(clamped, 0);
            else thumbScroll.scrollTo(clamped, 0);
        });
    }

    private void toggleChrome() {
        chromeVisible = !chromeVisible;
        animateBar(topBar, chromeVisible);
        if (ids.length > 1) animateBar(bottomBar, chromeVisible);
    }

    private static void animateBar(View bar, boolean show) {
        bar.animate().cancel();
        if (show) {
            bar.setVisibility(View.VISIBLE);
            bar.animate().alpha(1f).setDuration(180).start();
        } else {
            bar.animate().alpha(0f).setDuration(180)
                    .withEndAction(() -> bar.setVisibility(View.GONE)).start();
        }
    }

    private void openCurrent() {
        long id = ids[currentIndex];
        Uri uri = downloads.manager.getUriForDownloadedFile(id);
        PlayerActivity.openInAnotherApp(this, uri, downloads.manager.getMimeTypeForDownloadedFile(id));
    }

    private void shareCurrent() {
        long id = ids[currentIndex];
        Uri uri = downloads.manager.getUriForDownloadedFile(id);
        if (uri == null) {
            Toast.makeText(this, "文件可能已被移动或删除", Toast.LENGTH_SHORT).show();
            return;
        }
        String mime = downloads.manager.getMimeTypeForDownloadedFile(id);
        if (mime == null) mime = "image/*";
        Intent intent = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newUri(getContentResolver(), "图片", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, "分享图片"));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "请在系统文件应用中打开此文件", Toast.LENGTH_SHORT).show();
        }
    }

    private Button overlayButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(Color.WHITE);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class SnapPager extends HorizontalScrollView {
        private float downX;
        private boolean flung;

        SnapPager(Context context) {
            super(context);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                flung = false;
            }
            boolean handled = super.onTouchEvent(ev);
            if ((ev.getActionMasked() == MotionEvent.ACTION_UP
                    || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) && !flung) {
                snapToNearest(ev.getX() - downX);
            }
            return handled;
        }

        @Override
        public void fling(int velocityX) {
            flung = true;
            if (Math.abs(velocityX) > 450) {
                goToPage(currentIndex + (velocityX > 0 ? 1 : -1), true);
            } else {
                snapToNearest(0f);
            }
        }

        private void snapToNearest(float dragDelta) {
            if (pageWidth <= 0) return;
            int target = Math.round((float) getScrollX() / pageWidth);
            if (target == currentIndex && Math.abs(dragDelta) > pageWidth * 0.22f) {
                target = currentIndex + (dragDelta < 0 ? 1 : -1);
            }
            goToPage(target, true);
        }
    }
}
