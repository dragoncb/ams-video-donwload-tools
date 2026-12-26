package cn.linkvideo.downloader;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class ChatIcon extends Drawable {
    enum Shape { DOWNLOAD, CLIPBOARD, SEND, PLAY, PAUSE, SHARE, LINK, CHECK, BACK, FULLSCREEN, EXIT_FULLSCREEN }

    private final Shape shape;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    ChatIcon(Shape shape, int color) {
        this.shape = shape;
        paint.setColor(color);
        paint.setStrokeWidth(1.85f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        paint.setStyle(Paint.Style.STROKE);
        switch (shape) {
            case DOWNLOAD:
                line(canvas, 12, 3, 12, 14, 8, 10);
                line(canvas, 12, 14, 16, 10);
                line(canvas, 4, 15, 4, 20, 20, 20, 20, 15);
                break;
            case CLIPBOARD:
                line(canvas, 8, 5, 5, 5, 5, 21, 19, 21, 19, 5, 16, 5);
                canvas.drawRoundRect(8, 3, 16, 8, 1.6f, 1.6f, paint);
                line(canvas, 9, 12, 15, 12);
                line(canvas, 9, 16, 13, 16);
                break;
            case SEND:
                line(canvas, 5, 10, 12, 3, 19, 10);
                line(canvas, 12, 4, 12, 21);
                break;
            case PLAY:
                paint.setStyle(Paint.Style.FILL);
                line(canvas, 9, 5, 20, 12, 9, 19, 9, 5);
                break;
            case PAUSE:
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(6, 5, 10, 19, 1, 1, paint);
                canvas.drawRoundRect(14, 5, 18, 19, 1, 1, paint);
                break;
            case SHARE:
                line(canvas, 12, 15, 12, 3, 8, 7);
                line(canvas, 12, 3, 16, 7);
                line(canvas, 5, 11, 5, 21, 19, 21, 19, 11);
                break;
            case LINK:
                canvas.save();
                canvas.rotate(-42, 12, 12);
                canvas.drawRoundRect(3, 8, 12, 16, 3.5f, 3.5f, paint);
                canvas.drawRoundRect(12, 8, 21, 16, 3.5f, 3.5f, paint);
                canvas.restore();
                break;
            case CHECK:
                line(canvas, 5, 12, 10, 17, 19, 7);
                break;
            case BACK:
                line(canvas, 15, 5, 8, 12, 15, 19);
                break;
            case FULLSCREEN:
                line(canvas, 9, 4, 4, 4, 4, 9);
                line(canvas, 15, 4, 20, 4, 20, 9);
                line(canvas, 4, 15, 4, 20, 9, 20);
                line(canvas, 20, 15, 20, 20, 15, 20);
                break;
            case EXIT_FULLSCREEN:
                line(canvas, 4, 9, 9, 9, 9, 4);
                line(canvas, 20, 9, 15, 9, 15, 4);
                line(canvas, 9, 20, 9, 15, 4, 15);
                line(canvas, 15, 20, 15, 15, 20, 15);
                break;
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float... coordinates) {
        path.reset();
        path.moveTo(coordinates[0], coordinates[1]);
        for (int i = 2; i < coordinates.length; i += 2) {
            path.lineTo(coordinates[i], coordinates[i + 1]);
        }
        canvas.drawPath(path, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
