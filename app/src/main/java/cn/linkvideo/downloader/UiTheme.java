package cn.linkvideo.downloader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class UiTheme {
    private static final String PREFS = "ui_prefs";
    private static final String KEY_MODE = "theme_mode";
    private static final String KEY_NICKNAME = "nickname";
    private static final String DEFAULT_NICKNAME = "漂泊者";

    enum Mode {
        HOLO_LIGHT("星海全息（浅色科技）"),
        DEEP_HUD("深空全息 HUD（暗黑赛博）"),
        COMPANION("悬浮看板娘（二次元陪伴）");

        final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    final Mode mode;
    final boolean dark;
    final int canvas;
    final int headerBg;
    final int cardBg;
    final int cardBorder;
    final int outgoingBg;
    final int outgoingBorder;
    final int ink;
    final int muted;
    final int accent;
    final int pink;
    final int green;
    final int error;
    final int inputBg;
    final int inputBorder;
    final int divider;
    final int sendStart;
    final int sendEnd;
    final int sendDisabled;

    private UiTheme(Mode mode, boolean dark, int canvas, int headerBg, int cardBg, int cardBorder,
                    int outgoingBg, int outgoingBorder, int ink, int muted, int accent, int pink,
                    int green, int error, int inputBg, int inputBorder, int divider,
                    int sendStart, int sendEnd, int sendDisabled) {
        this.mode = mode;
        this.dark = dark;
        this.canvas = canvas;
        this.headerBg = headerBg;
        this.cardBg = cardBg;
        this.cardBorder = cardBorder;
        this.outgoingBg = outgoingBg;
        this.outgoingBorder = outgoingBorder;
        this.ink = ink;
        this.muted = muted;
        this.accent = accent;
        this.pink = pink;
        this.green = green;
        this.error = error;
        this.inputBg = inputBg;
        this.inputBorder = inputBorder;
        this.divider = divider;
        this.sendStart = sendStart;
        this.sendEnd = sendEnd;
        this.sendDisabled = sendDisabled;
    }

    static UiTheme of(Mode mode) {
        switch (mode) {
            case DEEP_HUD:
                return new UiTheme(mode, true,
                        0xff0b1020, 0xff0f162b, 0xff131c36, 0xff253b63,
                        0xff2a1e44, 0xff6e3e7a, 0xffe9f1ff, 0xff8da0c4,
                        0xff3ae8ff, 0xffff7ab8, 0xff36e3a8, 0xffff6b8b,
                        0xff172240, 0xff2a446e, 0xff1f2f52,
                        0xff2ce0ff, 0xffff62ab, 0xff273352);
            case COMPANION:
                return new UiTheme(mode, false,
                        0xfff8f4fc, 0xebffffff, 0xf7ffffff, 0xffeadcf2,
                        0xffffe7f3, 0xfff9c8e1, 0xff231d36, 0xff7e7294,
                        0xff7348c9, 0xffd63e85, 0xff14986a, 0xffb83254,
                        0xfff7f2fb, 0xffe9daf4, 0xffeedcf0,
                        0xffff74b2, 0xff59cfff, 0xffdfd4ec);
            case HOLO_LIGHT:
            default:
                return new UiTheme(Mode.HOLO_LIGHT, false,
                        0xfff3f7fc, 0xfaffffff, 0xffffffff, 0xffdce8f7,
                        0xffffecf5, 0xfff7cde2, 0xff162038, 0xff697a96,
                        0xff0095b8, 0xffe0488e, 0xff0ea874, 0xffc63558,
                        0xfff1f6fc, 0xffd7e6f7, 0xffe1ebf7,
                        0xff38d8ff, 0xffff6aa8, 0xffcfdce9);
        }
    }

    static Mode loadMode(Context context) {
        String name = prefs(context).getString(KEY_MODE, Mode.HOLO_LIGHT.name());
        try {
            return Mode.valueOf(name);
        } catch (IllegalArgumentException fallback) {
            return Mode.HOLO_LIGHT;
        }
    }

    static void saveMode(Context context, Mode mode) {
        prefs(context).edit().putString(KEY_MODE, mode.name()).apply();
    }

    static String loadNickname(Context context) {
        return prefs(context).getString(KEY_NICKNAME, DEFAULT_NICKNAME);
    }

    static void saveNickname(Context context, String nickname) {
        String cleaned = nickname == null ? "" : nickname.trim();
        if (cleaned.length() > 16) cleaned = cleaned.substring(0, 16);
        prefs(context).edit().putString(KEY_NICKNAME, cleaned).apply();
    }

    static String greetingPrefix(String nickname) {
        if (nickname == null || nickname.trim().isEmpty()) return "";
        return nickname.trim() + "，";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static final class HudDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int background;
        private final int step;
        private final boolean dots;

        HudDrawable(int background, int lineColor, int step, boolean dots) {
            this.background = background;
            this.step = Math.max(8, step);
            this.dots = dots;
            paint.setColor(lineColor);
            paint.setStrokeWidth(1f);
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            canvas.drawColor(background);
            if (dots) {
                for (int y = step / 2; y < h; y += step) {
                    for (int x = step / 2; x < w; x += step) {
                        canvas.drawCircle(x, y, 1.4f, paint);
                    }
                }
            } else {
                for (int x = step; x < w; x += step) {
                    canvas.drawLine(x, 0, x, h, paint);
                }
                for (int y = step; y < h; y += step) {
                    canvas.drawLine(0, y, w, y, paint);
                }
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
