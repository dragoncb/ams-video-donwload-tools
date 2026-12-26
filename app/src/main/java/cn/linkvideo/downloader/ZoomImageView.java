package cn.linkvideo.downloader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewParent;
import android.widget.ImageView;

final class ZoomImageView extends ImageView {
    private static final float MIN_SCALE = 1f;
    private static final float DOUBLE_TAP_SCALE = 2.5f;
    private static final float MAX_SCALE = 5f;

    private final Matrix matrix = new Matrix();
    private final float[] values = new float[9];
    private final RectF drawableRect = new RectF();
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private float baseScale = 1f;
    private float currentScale = 1f;
    private Runnable onSingleTap;

    ZoomImageView(Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float target = clamp(currentScale * factor, MIN_SCALE, MAX_SCALE);
                float applied = target / currentScale;
                if (Math.abs(applied - 1f) > 0.0001f) {
                    matrix.postScale(applied, applied, detector.getFocusX(), detector.getFocusY());
                    currentScale = target;
                    fixBounds();
                    setImageMatrix(matrix);
                }
                return true;
            }
        });
        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onSingleTap != null) onSingleTap.run();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (currentScale > 1.05f) {
                    fitToView();
                } else {
                    float factor = DOUBLE_TAP_SCALE / currentScale;
                    matrix.postScale(factor, factor, e.getX(), e.getY());
                    currentScale = DOUBLE_TAP_SCALE;
                    fixBounds();
                    setImageMatrix(matrix);
                }
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (currentScale <= 1.01f) return false;
                RectF rect = mappedRect();
                boolean canPanLeft = rect.right > getWidth() + 1f;
                boolean canPanRight = rect.left < -1f;
                if ((distanceX > 0 && !canPanLeft) || (distanceX < 0 && !canPanRight)) {
                    ViewParent parent = getParent();
                    if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
                    return false;
                }
                matrix.postTranslate(-distanceX, -distanceY);
                fixBounds();
                setImageMatrix(matrix);
                return true;
            }
        });
    }

    void setOnSingleTapListener(Runnable listener) {
        this.onSingleTap = listener;
    }

    void resetZoom() {
        if (currentScale > 1.01f) fitToView();
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        post(this::fitToView);
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        post(this::fitToView);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) fitToView();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        ViewParent parent = getParent();
        if (parent != null) {
            boolean zoomed = currentScale > 1.01f || event.getPointerCount() > 1;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                parent.requestDisallowInterceptTouchEvent(zoomed);
            } else if (event.getPointerCount() > 1) {
                parent.requestDisallowInterceptTouchEvent(true);
            }
        }
        scaleDetector.onTouchEvent(event);
        if (!scaleDetector.isInProgress()) {
            gestureDetector.onTouchEvent(event);
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (currentScale < 1.01f) fitToView();
        }
        return true;
    }

    private void fitToView() {
        Drawable drawable = getDrawable();
        int viewW = getWidth();
        int viewH = getHeight();
        if (drawable == null || viewW <= 0 || viewH <= 0) return;
        int imgW = drawable.getIntrinsicWidth();
        int imgH = drawable.getIntrinsicHeight();
        if (imgW <= 0 || imgH <= 0) return;

        matrix.reset();
        baseScale = Math.min((float) viewW / imgW, (float) viewH / imgH);
        currentScale = MIN_SCALE;
        float dx = (viewW - imgW * baseScale) * 0.5f;
        float dy = (viewH - imgH * baseScale) * 0.5f;
        matrix.postScale(baseScale, baseScale);
        matrix.postTranslate(dx, dy);
        setImageMatrix(matrix);
    }

    private void fixBounds() {
        RectF rect = mappedRect();
        if (rect.isEmpty()) return;
        int viewW = getWidth();
        int viewH = getHeight();
        float dx = 0f;
        float dy = 0f;
        if (rect.width() <= viewW) {
            dx = (viewW - rect.width()) * 0.5f - rect.left;
        } else if (rect.left > 0f) {
            dx = -rect.left;
        } else if (rect.right < viewW) {
            dx = viewW - rect.right;
        }
        if (rect.height() <= viewH) {
            dy = (viewH - rect.height()) * 0.5f - rect.top;
        } else if (rect.top > 0f) {
            dy = -rect.top;
        } else if (rect.bottom < viewH) {
            dy = viewH - rect.bottom;
        }
        if (dx != 0f || dy != 0f) matrix.postTranslate(dx, dy);
    }

    private RectF mappedRect() {
        Drawable drawable = getDrawable();
        if (drawable == null) {
            drawableRect.setEmpty();
            return drawableRect;
        }
        drawableRect.set(0f, 0f, drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());
        matrix.mapRect(drawableRect);
        return drawableRect;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
