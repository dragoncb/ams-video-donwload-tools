package cn.linkvideo.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;
    private final Map<Downloads.Message, Integer> carouselPages = new HashMap<>();
    private Downloads downloads;
    private UiTheme theme;
    private String nickname;
    private EditText input;
    private ImageView send;
    private Button xAccountButton;
    private TextView companionSpeech;
    private ScrollView scroll;
    private LinearLayout conversation;
    private String rendered;
    private Downloads.Message renderedLastMessage;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        XWebSession.ensureRestored(this);
        downloads = Downloads.get(this);
        theme = UiTheme.of(UiTheme.loadMode(this));
        nickname = UiTheme.loadNickname(this);
        buildScreen(saved == null ? "" : saved.getString("input", ""));
        if (saved == null) receiveShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receiveShare(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (input != null) state.putString("input", input.getText().toString());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onStart() {
        super.onStart();
        downloads.changed = refresh;
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateXAccountButton();
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(refresh);
        if (downloads.changed == refresh) downloads.changed = null;
        super.onStop();
    }

    private void receiveShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (shared == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            shared = intent.getClipData().getItemAt(0).getText();
        }
        if (!TextUtils.isEmpty(shared)) setDraft(shared);
    }

    private void rebuildScreen() {
        String draft = input == null ? "" : input.getText().toString();
        rendered = null;
        renderedLastMessage = null;
        buildScreen(draft);
        updateXAccountButton();
        refresh();
    }

    private void buildScreen(String initialDraft) {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(theme.dark ? 0
                : (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));

        LinearLayout root = column();
        applyCanvasBackground(root);
        root.setFocusableInTouchMode(true);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        setContentView(root);

        companionSpeech = null;
        if (theme.mode == UiTheme.Mode.DEEP_HUD) {
            root.addView(buildDeepHudHeader());
        } else if (theme.mode == UiTheme.Mode.COMPANION) {
            root.addView(buildCompanionHeader());
        } else {
            root.addView(buildHoloLightHeader());
            divider(root);
        }

        FrameLayout bodyStage = new FrameLayout(this);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(dp(14), 0, dp(14), 0);
        conversation = column();
        conversation.setPadding(0, dp(9), 0, theme.mode == UiTheme.Mode.COMPANION ? dp(140) : dp(16));
        scroll.addOnLayoutChangeListener((view, left, top, right, bottom,
                                          oldLeft, oldTop, oldRight, oldBottom) -> {
            int oldHeight = oldBottom - oldTop;
            if (oldHeight > 0 && oldHeight != bottom - top
                    && scroll.getScrollY() + oldHeight + dp(24) >= conversation.getBottom()) {
                scrollToLatest();
            }
        });
        scroll.addView(conversation);
        bodyStage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        if (theme.mode == UiTheme.Mode.COMPANION) {
            bodyStage.addView(buildCompanionOverlay());
        }
        root.addView(bodyStage, new LinearLayout.LayoutParams(-1, 0, 1f));
        divider(root);

        LinearLayout composer = new LinearLayout(this);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(12), dp(9), dp(12), dp(9));
        composer.setBackgroundColor(theme.headerBg);
        LinearLayout field = new LinearLayout(this);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(borderedBox(theme.inputBg, theme.inputBorder, 18));
        ImageView paste = icon(ChatIcon.Shape.CLIPBOARD, theme.accent, 19);
        paste.setContentDescription("粘贴");
        paste.setBackground(ripple(Color.TRANSPARENT, 18));
        paste.setOnClickListener(view -> paste());
        field.addView(paste, new LinearLayout.LayoutParams(dp(46), dp(46)));

        input = new EditText(this);
        input.setTextSize(15);
        input.setTextColor(theme.ink);
        input.setHintTextColor(theme.muted);
        input.setHint(theme.mode == UiTheme.Mode.DEEP_HUD ? "输入或粘贴分享链接…" : "粘贴链接发送给爱弥斯…");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setMaxLines(4);
        input.setMinHeight(dp(46));
        input.setPadding(0, dp(8), dp(11), dp(8));
        input.setBackground(null);
        input.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(16000)});
        field.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        composer.addView(field, new LinearLayout.LayoutParams(0, -2, 1f));

        send = icon(ChatIcon.Shape.SEND, theme.dark ? 0xff0b1020 : Color.WHITE, 20);
        send.setContentDescription("发送");
        send.setOnClickListener(view -> send());
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        sendParams.setMarginStart(dp(8));
        composer.addView(send, sendParams);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendButton();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        if (!initialDraft.isEmpty()) setDraft(initialDraft);
        root.addView(composer);
        updateSendButton();
        root.requestFocus();
    }

    private void applyCanvasBackground(View root) {
        if (theme.mode == UiTheme.Mode.HOLO_LIGHT) {
            root.setBackground(new UiTheme.HudDrawable(theme.canvas, 0x1600a8c8, dp(22), false));
        } else if (theme.mode == UiTheme.Mode.DEEP_HUD) {
            root.setBackground(new UiTheme.HudDrawable(theme.canvas, 0x263ae8ff, dp(20), true));
        } else {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] {0xfffdf5fa, 0xfff3f7ff, 0xffeef9ff});
            root.setBackground(bg);
        }
    }

    private View buildHoloLightHeader() {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(14), dp(10), dp(12), dp(10));
        heading.setBackgroundColor(theme.headerBg);

        heading.addView(avatarBadge(42, true));

        LinearLayout headingText = column();
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, -2, 1f);
        headingParams.setMarginStart(dp(10));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(label("爱弥斯助手", 18, theme.ink, true));
        TextView botTag = label("BOT", 10, theme.accent, true);
        botTag.setPadding(dp(6), dp(2), dp(6), dp(2));
        botTag.setBackground(borderedBox(0xffe6f9ff, 0xffb8efff, 6));
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
        tagLp.setMarginStart(dp(6));
        titleRow.addView(botTag, tagLp);
        headingText.addView(titleRow);
        add(headingText, label("快手 · 抖音 · B 站 · 微博 · 小红书 · X", 11, theme.muted, false), 3);
        heading.addView(headingText, headingParams);

        Button styleBtn = pillButton("外观", 0xffeef8ff, 0xffcbeeff, theme.accent);
        styleBtn.setOnClickListener(v -> showThemeAndNicknameDialog());
        heading.addView(styleBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        xAccountButton = pillButton("X 账号", 0xfffff0f7, 0xffffd0e5, theme.pink);
        xAccountButton.setOnClickListener(view -> showXAccount());
        LinearLayout.LayoutParams accountParams = new LinearLayout.LayoutParams(-2, dp(36));
        accountParams.setMarginStart(dp(6));
        heading.addView(xAccountButton, accountParams);
        return heading;
    }

    private View buildDeepHudHeader() {
        LinearLayout wrapper = column();
        wrapper.setBackgroundColor(theme.canvas);

        FrameLayout banner = new FrameLayout(this);
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setImageResource(R.drawable.aemeath_banner);
        art.setAlpha(0.88f);
        banner.addView(art, new FrameLayout.LayoutParams(-1, -1));

        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x660b1020, 0x220b1020, 0xf50b1020}));
        banner.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout topActions = new LinearLayout(this);
        topActions.setGravity(Gravity.CENTER_VERTICAL);
        Button styleBtn = pillButton("外观", 0xb80f1830, 0x733ae8ff, 0xff7bf2ff);
        styleBtn.setOnClickListener(v -> showThemeAndNicknameDialog());
        topActions.addView(styleBtn, new LinearLayout.LayoutParams(-2, dp(34)));

        xAccountButton = pillButton("X 账号", 0xb80f1830, 0x73ff7ab8, 0xffff9ac8);
        xAccountButton.setOnClickListener(view -> showXAccount());
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(-2, dp(34));
        xLp.setMarginStart(dp(6));
        topActions.addView(xAccountButton, xLp);
        FrameLayout.LayoutParams actionsLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        actionsLp.setMargins(0, dp(10), dp(12), 0);
        banner.addView(topActions, actionsLp);

        LinearLayout bottomMeta = column();
        LinearLayout statusLine = new LinearLayout(this);
        statusLine.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        dot.setBackground(box(0xff3ae8ff, 4));
        statusLine.addView(dot, new LinearLayout.LayoutParams(dp(7), dp(7)));
        TextView unit = label("AEMEATH // UNIT-01", 10, 0xff6cecff, true);
        unit.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams unitLp = new LinearLayout.LayoutParams(-2, -2);
        unitLp.setMarginStart(dp(6));
        statusLine.addView(unit, unitLp);
        bottomMeta.addView(statusLine);
        add(bottomMeta, label("爱弥斯 · 媒体解析终端", 18, Color.WHITE, true), 3);

        FrameLayout.LayoutParams metaLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.START);
        metaLp.setMargins(dp(14), 0, dp(14), dp(10));
        banner.addView(bottomMeta, metaLp);
        wrapper.addView(banner, new LinearLayout.LayoutParams(-1, dp(136)));

        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setPadding(dp(14), dp(2), dp(14), dp(8));
        String[] names = {"X", "小红书", "微博", "抖音", "B 站", "快手"};
        for (int i = 0; i < names.length; i++) {
            int bg = i == 0 ? 0x223ae8ff : (i == 1 ? 0x24ff75b5 : 0x12ffffff);
            int stroke = i == 0 ? 0x553ae8ff : (i == 1 ? 0x55ff75b5 : 0x22ffffff);
            int fg = i == 0 ? 0xff78efff : (i == 1 ? 0xffff9ac8 : 0xffa7b8d8);
            TextView chip = label(names[i], 11, fg, true);
            chip.setPadding(dp(9), dp(3), dp(9), dp(3));
            chip.setBackground(borderedBox(bg, stroke, 8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.setMarginStart(dp(6));
            chips.addView(chip, lp);
        }
        chipsScroll.addView(chips);
        wrapper.addView(chipsScroll);
        return wrapper;
    }

    private View buildCompanionHeader() {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(12), dp(8), dp(10), dp(8));
        heading.setBackground(borderedBox(theme.headerBg, theme.divider, 18));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.setMargins(dp(12), dp(8), dp(12), dp(4));
        heading.setLayoutParams(cardLp);

        heading.addView(avatarBadge(36, false));

        LinearLayout textCol = column();
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, -2, 1f);
        textLp.setMarginStart(dp(9));
        textCol.addView(label("爱弥斯 · 媒体小助手", 16, theme.ink, true));
        add(textCol, label("全平台图片 & 视频下载", 11, theme.muted, false), 2);
        heading.addView(textCol, textLp);

        Button styleBtn = pillButton("外观", 0xfffff0f7, 0xffffcfe6, theme.pink);
        styleBtn.setOnClickListener(v -> showThemeAndNicknameDialog());
        heading.addView(styleBtn, new LinearLayout.LayoutParams(-2, dp(34)));

        xAccountButton = pillButton("X 账号", 0xfff4ecff, 0xffdfd0f7, theme.accent);
        xAccountButton.setOnClickListener(view -> showXAccount());
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(-2, dp(34));
        xLp.setMarginStart(dp(6));
        heading.addView(xAccountButton, xLp);
        return heading;
    }

    private View buildCompanionOverlay() {
        LinearLayout dock = column();
        dock.setGravity(Gravity.END);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        dockLp.setMargins(0, 0, dp(6), dp(4));
        dock.setLayoutParams(dockLp);

        companionSpeech = label("", 11, theme.ink, true);
        companionSpeech.setPadding(dp(10), dp(6), dp(10), dp(6));
        companionSpeech.setBackground(borderedBox(0xf2ffffff, 0xffb8efff, 14));
        companionSpeech.setElevation(dp(3));
        companionSpeech.setOnClickListener(v -> paste());
        LinearLayout.LayoutParams speechLp = new LinearLayout.LayoutParams(-2, -2);
        speechLp.setMarginEnd(dp(8));
        speechLp.bottomMargin = dp(2);
        dock.addView(companionSpeech, speechLp);

        ImageView stand = new ImageView(this);
        stand.setImageResource(R.drawable.aemeath_stand);
        stand.setScaleType(ImageView.ScaleType.FIT_END);
        stand.setContentDescription("爱弥斯助手");
        stand.setOnClickListener(v -> paste());
        stand.setOnLongClickListener(v -> {
            showThemeAndNicknameDialog();
            return true;
        });
        dock.addView(stand, new LinearLayout.LayoutParams(dp(110), dp(142)));
        updateCompanionSpeech();
        return dock;
    }

    private void updateCompanionSpeech() {
        if (companionSpeech == null) return;
        if (downloads.resolving) {
            companionSpeech.setText("正在努力抓取信号中… ⚡");
        } else {
            companionSpeech.setText(UiTheme.greetingPrefix(nickname) + "点我粘贴链接~ ✨");
        }
    }

    private View avatarBadge(int sizeDp, boolean onlineDot) {
        FrameLayout frame = new FrameLayout(this);
        int size = dp(sizeDp);
        frame.setLayoutParams(new LinearLayout.LayoutParams(size, size));

        View ring = new View(this);
        ring.setBackground(gradient(0xff38e8ff, 0xffff7bb5, sizeDp / 2));
        frame.addView(ring, new FrameLayout.LayoutParams(-1, -1));

        ImageView img = new ImageView(this);
        img.setImageResource(R.drawable.aemeath_avatar);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        img.setClipToOutline(true);
        FrameLayout.LayoutParams imgLp = new FrameLayout.LayoutParams(-1, -1);
        int inset = dp(2);
        imgLp.setMargins(inset, inset, inset, inset);
        frame.addView(img, imgLp);

        if (onlineDot) {
            View dot = new View(this);
            dot.setBackground(borderedBox(0xff1ee3a0, Color.WHITE, 6));
            FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(11), dp(11),
                    Gravity.BOTTOM | Gravity.END);
            frame.addView(dot, dotLp);
        }
        return frame;
    }

    private View buildWelcomeItem() {
        String prefix = UiTheme.greetingPrefix(nickname);
        if (theme.mode == UiTheme.Mode.HOLO_LIGHT) {
            FrameLayout hero = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {0xffffffff, 0xffedf9ff, 0xfffff1f8});
            bg.setCornerRadius(dp(18));
            bg.setStroke(dp(1), 0xffd5e8fa);
            hero.setBackground(bg);
            hero.setClipToOutline(true);
            hero.setOnClickListener(v -> showThemeAndNicknameDialog());

            ImageView stand = new ImageView(this);
            stand.setImageResource(R.drawable.aemeath_stand);
            stand.setScaleType(ImageView.ScaleType.FIT_END);
            FrameLayout.LayoutParams standLp = new FrameLayout.LayoutParams(dp(102), dp(130),
                    Gravity.BOTTOM | Gravity.END);
            standLp.setMargins(0, dp(4), dp(2), 0);
            hero.addView(stand, standLp);

            LinearLayout textCol = column();
            textCol.setPadding(dp(14), dp(13), dp(104), dp(13));
            TextView os = label("AEMEATH-OS // ONLINE", 10, theme.accent, true);
            os.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            textCol.addView(os);

            TextView greet = label(prefix + "发来链接就好啦♪\n视频和高清多图都交给我解析！", 14, theme.ink, true);
            add(textCol, greet, 5);

            LinearLayout tags = new LinearLayout(this);
            TextView t1 = label("⚡ 多图轮播", 11, theme.muted, false);
            t1.setPadding(dp(7), dp(3), dp(7), dp(3));
            t1.setBackground(borderedBox(0xe6ffffff, 0xffdce8f5, 8));
            tags.addView(t1);
            TextView t2 = label("✎ 改称呼 / 风格", 11, theme.pink, true);
            t2.setPadding(dp(7), dp(3), dp(7), dp(3));
            t2.setBackground(borderedBox(0xe6ffffff, 0xffffcfe6, 8));
            LinearLayout.LayoutParams t2Lp = new LinearLayout.LayoutParams(-2, -2);
            t2Lp.setMarginStart(dp(6));
            tags.addView(t2, t2Lp);
            add(textCol, tags, 8);

            hero.addView(textCol, new FrameLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            hero.setLayoutParams(lp);
            return hero;
        }
        if (theme.mode == UiTheme.Mode.DEEP_HUD) {
            return label("[AI] " + prefix + "信号连接稳定。把视频或图文链接发给我，马上帮你无损捕获 ✨",
                    13, 0xffcfe2ff, false);
        }
        return label(prefix + "把分享链接发给我吧♪ 图片和视频都会自动帮你保存好。", 14, theme.ink, false);
    }

    private void showThemeAndNicknameDialog() {
        LinearLayout form = column();
        form.setPadding(dp(22), dp(12), dp(22), dp(4));

        form.addView(label("选择主界面风格", 13, theme.dark ? 0xff44506a : 0xff5a667e, true));
        RadioGroup group = new RadioGroup(this);
        UiTheme.Mode[] modes = UiTheme.Mode.values();
        for (int i = 0; i < modes.length; i++) {
            RadioButton radio = new RadioButton(this);
            radio.setId(1000 + i);
            radio.setText("方案 " + (i + 1) + " · " + modes[i].label);
            radio.setTextSize(14);
            radio.setPadding(dp(4), dp(8), dp(4), dp(8));
            group.addView(radio);
            if (modes[i] == theme.mode) group.check(radio.getId());
        }
        LinearLayout.LayoutParams groupLp = new LinearLayout.LayoutParams(-1, -2);
        groupLp.topMargin = dp(6);
        form.addView(group, groupLp);

        TextView nickLabel = label("爱弥斯对你的称呼（可自定义）", 13, 0xff5a667e, true);
        LinearLayout.LayoutParams nickLabelLp = new LinearLayout.LayoutParams(-1, -2);
        nickLabelLp.topMargin = dp(14);
        form.addView(nickLabel, nickLabelLp);

        EditText nickInput = new EditText(this);
        nickInput.setSingleLine(true);
        nickInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        nickInput.setHint("如：漂泊者、小伙伴（留空则不显示称呼）");
        nickInput.setText(nickname);
        nickInput.setSelection(nickInput.length());
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = dp(4);
        form.addView(nickInput, inputLp);

        new AlertDialog.Builder(this).setTitle("外观与称呼设置").setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", (dialog, which) -> {
                    int checked = group.getCheckedRadioButtonId() - 1000;
                    UiTheme.Mode chosen = (checked >= 0 && checked < modes.length)
                            ? modes[checked] : theme.mode;
                    String newNick = nickInput.getText().toString().trim();
                    UiTheme.saveMode(this, chosen);
                    UiTheme.saveNickname(this, newNick);
                    theme = UiTheme.of(chosen);
                    nickname = UiTheme.loadNickname(this);
                    rebuildScreen();
                })
                .show();
    }

    private void updateXAccountButton() {
        if (xAccountButton != null) {
            xAccountButton.setText(XWebSession.loggedIn() ? "X 已登录" : "X 账号");
        }
    }

    private void showXAccount() {
        if (!XWebSession.loggedIn()) {
            showXCookieDialog();
            return;
        }
        new AlertDialog.Builder(this).setTitle("X 账号")
                .setMessage("已登录 X 账号。发送 X 链接时会自动使用当前登录状态解析图片和视频（支持敏感和受限内容）。")
                .setPositiveButton("关闭", null)
                .setNeutralButton("更换 Cookie", (dialog, which) -> showXCookieDialog())
                .setNegativeButton("退出登录", (dialog, which) -> XWebSession.logout(this, () -> {
                    if (!isDestroyed()) updateXAccountButton();
                    Toast.makeText(getApplicationContext(), "已退出 X 账号。", Toast.LENGTH_SHORT).show();
                }))
                .show();
    }

    private void showXCookieDialog() {
        LinearLayout form = column();
        form.setPadding(dp(24), dp(12), dp(24), dp(4));
        form.addView(label("在正常浏览器登录 x.com 后，复制 auth_token 的值（或整段 Cookie）粘贴到下方即可：",
                14, 0xff201d35, false));
        EditText cookieInput = new EditText(this);
        cookieInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cookieInput.setMinLines(2);
        cookieInput.setMaxLines(5);
        cookieInput.setHint("粘贴 auth_token 或 Cookie");
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
        inputParams.topMargin = dp(10);
        form.addView(cookieInput, inputParams);

        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("登录 X 账号").setView(form)
                .setNegativeButton("取消", null)
                .setNeutralButton("网页登录", (window, which) -> startActivity(new Intent(this, XLoginActivity.class)))
                .setPositiveButton("保存登录", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                XWebSession.importCookies(this, cookieInput.getText().toString());
                updateXAccountButton();
                Toast.makeText(getApplicationContext(), "X 账号已登录", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            } catch (java.io.IOException error) {
                Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void updateSendButton() {
        if (send == null || input == null) return;
        boolean enabled = !downloads.resolving && !input.getText().toString().trim().isEmpty();
        send.setEnabled(enabled);
        if (enabled) {
            send.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                    gradient(theme.sendStart, theme.sendEnd, 16), box(Color.WHITE, 16)));
        } else {
            send.setBackground(box(theme.sendDisabled, 16));
        }
    }

    private void paste() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = clipboard.getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        if (TextUtils.isEmpty(text)) {
            Toast.makeText(this, "剪贴板里没有文本链接", Toast.LENGTH_SHORT).show();
        } else {
            setDraft(text);
        }
    }

    private void setDraft(CharSequence text) {
        input.setText(text);
        input.setSelection(input.length());
    }

    private void send() {
        if (!downloads.send(input.getText().toString())) return;
        input.setText("");
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    private void refresh() {
        handler.removeCallbacks(refresh);
        updateSendButton();
        updateCompanionSpeech();
        Map<Long, Downloads.Job> jobs = new HashMap<>();
        StringBuilder fingerprint = new StringBuilder();
        fingerprint.append(theme.mode.name()).append('|').append(nickname).append('\n');
        boolean active = false;
        for (Downloads.Job job : downloads.conversationJobs()) {
            jobs.put(job.id, job);
            active |= job.active();
        }
        for (Downloads.Message message : downloads.messages) {
            fingerprint.append(message.text.length()).append(':').append(message.text)
                    .append('/').append(message.reply);
            for (long id : message.downloadIds) {
                Downloads.Job job = jobs.get(id);
                fingerprint.append('/').append(id);
                if (job != null) fingerprint.append('/').append(job.status).append('/')
                        .append(job.reason).append('/').append(job.percent());
            }
            fingerprint.append('\n');
        }
        if (!fingerprint.toString().equals(rendered)) {
            Downloads.Message last = downloads.messages.isEmpty() ? null
                    : downloads.messages.get(downloads.messages.size() - 1);
            boolean follow = !scroll.canScrollVertically(1) || renderedLastMessage != last;
            rendered = fingerprint.toString();
            renderedLastMessage = last;
            conversation.removeAllViews();

            View welcome = buildWelcomeItem();
            if (theme.mode == UiTheme.Mode.HOLO_LIGHT) {
                conversation.addView(welcome);
            } else {
                bubble(welcome, false, false);
            }

            for (Downloads.Message message : downloads.messages) {
                if (!message.text.isEmpty()) bubble(outgoing(message.text), true, false);
                List<Downloads.Job> completedPhotos = new ArrayList<>();
                for (long id : message.downloadIds) {
                    Downloads.Job job = jobs.get(id);
                    if (job != null && job.status == DownloadManager.STATUS_SUCCESSFUL && job.image()) {
                        completedPhotos.add(job);
                    }
                }
                boolean groupedPhotos = completedPhotos.size() >= 2;
                if (groupedPhotos) bubble(photoCarouselCard(message, completedPhotos), false, true);
                for (long id : message.downloadIds) {
                    Downloads.Job job = jobs.get(id);
                    if (groupedPhotos && job != null
                            && job.status == DownloadManager.STATUS_SUCCESSFUL && job.image()) {
                        continue;
                    }
                    bubble(reply(message, job, true), false,
                            job != null && job.status == DownloadManager.STATUS_SUCCESSFUL);
                }
                if (message.downloadIds.isEmpty() || !message.reply.isEmpty()) {
                    bubble(reply(message, null, false), false, false);
                }
            }
            if (follow) scrollToLatest();
        }
        if (active) handler.postDelayed(refresh, 1200);
    }

    private void scrollToLatest() {
        scroll.post(() -> scroll.scrollTo(0, conversation.getBottom()));
    }

    private View outgoing(String text) {
        URI link = Links.fromShare(text);
        if (link == null) return messageText(text, theme.ink);
        LinearLayout preview = column();
        ChatIcon linkIcon = new ChatIcon(ChatIcon.Shape.LINK, theme.pink);
        linkIcon.setBounds(0, 0, dp(14), dp(14));
        TextView website = label(Links.platform(link).label + "  ·  " + link.getHost(), 12, theme.pink, true);
        website.setCompoundDrawablesRelative(linkIcon, null, null, null);
        website.setCompoundDrawablePadding(dp(5));
        website.setSingleLine(true);
        website.setEllipsize(TextUtils.TruncateAt.END);
        preview.addView(website);
        int start = text.indexOf("http");
        String caption = start > 0 ? text.substring(0, start).trim() : link.toString();
        TextView summary = label(caption.isEmpty() ? link.toString() : caption, 14, theme.ink, false);
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        add(preview, summary, 5);
        preview.setOnClickListener(view -> {
            TextView body = messageText(text, 0xff201d35);
            body.setPadding(dp(24), dp(13), dp(24), dp(8));
            ScrollView textScroll = new ScrollView(this);
            textScroll.addView(body);
            new AlertDialog.Builder(this).setTitle("分享原文").setView(textScroll)
                    .setPositiveButton("关闭", null).show();
        });
        return preview;
    }

    private View reply(Downloads.Message message, Downloads.Job job, boolean queued) {
        if (job == null && message.reply.isEmpty() && !queued) {
            String waiting = theme.mode == UiTheme.Mode.DEEP_HUD
                    ? "DECODING STREAM // 正在解析媒体链接…" : "正在扫描媒体信号，请稍候… ⚡";
            return messageText(waiting, theme.accent);
        }
        if (job != null && job.status == DownloadManager.STATUS_SUCCESSFUL) return mediaCard(job);
        LinearLayout card = column();
        if (job == null) {
            String text = queued ? "文件可能已被移走或删除。" : message.reply;
            boolean canceled = text.startsWith("已取消");
            TextView detail = label(text, 14, canceled ? theme.muted : theme.error, false);
            if (canceled && message.downloadIds.isEmpty() && Links.fromShare(message.text) != null) {
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
                row.addView(retryButton(message), new LinearLayout.LayoutParams(-2, dp(42)));
                return row;
            }
            card.addView(detail);
            if (!canceled) addRetry(card, message);
            return card;
        }
        TextView title = label(job.title, 15, theme.ink, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);
        String state = job.state();
        if (job.platform != null) state = job.platform + " · " + state;
        add(card, label(state, 12, job.status == DownloadManager.STATUS_FAILED ? theme.error : theme.muted, false), 4);

        if (job.active()) {
            if (job.status == DownloadManager.STATUS_RUNNING && job.total > 0) {
                ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                progress.setProgressTintList(ColorStateList.valueOf(theme.accent));
                progress.setProgress(job.percent());
                add(card, progress, 5);
            }
            Button cancel = button("取消下载", theme.inputBg);
            cancel.setOnClickListener(view -> confirmCancellation(message, job.id));
            addAction(card, cancel);
        } else {
            addRetry(card, message);
        }
        return card;
    }

    private View mediaCard(Downloads.Job job) {
        LinearLayout card = column();
        int width = bubbleWidth(false);
        FrameLayout poster = new FrameLayout(this);
        poster.setBackground(gradient(0xff2c3e68, 0xff11182d, 0));
        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.addView(thumbnail, new FrameLayout.LayoutParams(-1, -1));
        Uri uri = downloads.manager.getUriForDownloadedFile(job.id);
        if (job.image()) {
            poster.setContentDescription("查看图片 " + job.title);
            poster.setOnClickListener(view -> showPhoto(job, uri));
            VideoPreviews.display(this, uri, thumbnail, null);
        } else {
            attachVideoPreview(job, uri, poster, thumbnail);
        }
        poster.setForeground(ripple(Color.TRANSPARENT, 0));
        card.addView(poster, new LinearLayout.LayoutParams(-1, Math.round(width * (job.image() ? .63f : .50f))));

        LinearLayout details = column();
        details.setPadding(dp(13), dp(11), dp(13), dp(9));
        TextView title = label(job.title, 15, theme.ink, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(title);
        String fileInfo = job.platform == null ? "" : job.platform + "  ·  ";
        fileInfo += job.image() ? "图片" : "视频";
        long bytes = Math.max(job.bytes, job.total);
        if (bytes > 0) fileInfo += "  ·  " + Formatter.formatShortFileSize(this, bytes);
        add(details, label(fileInfo, 12, theme.muted, false), 5);
        card.addView(details);
        divider(card);
        card.addView(fileActions(job));
        return card;
    }

    private void attachVideoPreview(Downloads.Job job, Uri uri, FrameLayout poster, ImageView thumbnail) {
        View shade = new View(this);
        GradientDrawable scrim = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x00000000, 0x00000000, 0x660b1020});
        shade.setBackground(scrim);
        poster.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        ImageView play = icon(ChatIcon.Shape.PLAY, theme.dark ? 0xff7bf2ff : theme.ink, 21);
        play.setBackground(theme.dark ? borderedBox(0xc80b1020, 0xff3ae8ff, 24) : box(0xfaffffff, 24));
        poster.addView(play, new FrameLayout.LayoutParams(dp(47), dp(47), Gravity.CENTER));
        poster.setContentDescription("播放 " + job.title);
        poster.setOnClickListener(view -> startActivity(PlayerActivity.intent(this, job.id, job.title)));

        TextView duration = label("", 11, Color.WHITE, true);
        duration.setVisibility(View.GONE);
        duration.setPadding(dp(7), dp(4), dp(7), dp(4));
        duration.setBackground(box(0xb810182c, 6));
        FrameLayout.LayoutParams timeParams = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.END);
        timeParams.setMargins(dp(9), 0, dp(9), dp(9));
        poster.addView(duration, timeParams);
        VideoPreviews.display(this, uri, thumbnail, duration);
    }

    private View fileActions(Downloads.Job job) {
        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(13), 0, dp(5), 0);
        ChatIcon check = new ChatIcon(ChatIcon.Shape.CHECK, theme.green);
        check.setBounds(0, 0, dp(14), dp(14));
        TextView saved = label("已保存", 12, theme.green, true);
        saved.setCompoundDrawablePadding(dp(5));
        saved.setCompoundDrawablesRelative(check, null, null, null);
        footer.addView(saved, new LinearLayout.LayoutParams(0, -2, 1f));
        Button external = button("其他应用", Color.TRANSPARENT);
        external.setOnClickListener(view -> externalViewer(job.id));
        footer.addView(external, new LinearLayout.LayoutParams(-2, dp(46)));
        Button share = button("分享文件", Color.TRANSPARENT);
        share.setTextColor(theme.pink);
        ChatIcon shareIcon = new ChatIcon(ChatIcon.Shape.SHARE, theme.pink);
        shareIcon.setBounds(0, 0, dp(15), dp(15));
        share.setCompoundDrawablePadding(dp(5));
        share.setCompoundDrawablesRelative(shareIcon, null, null, null);
        share.setOnClickListener(view -> shareFile(job.id));
        footer.addView(share, new LinearLayout.LayoutParams(-2, dp(46)));
        return footer;
    }

    private View photoCarouselCard(Downloads.Message message, List<Downloads.Job> photos) {
        LinearLayout card = column();
        int width = bubbleWidth(false);
        int height = Math.round(width * 0.66f);
        int count = photos.size();
        int savedPage = carouselPages.getOrDefault(message, 0);
        int[] current = {Math.max(0, Math.min(count - 1, savedPage))};

        long[] allIds = new long[count];
        String[] allTitles = new String[count];
        for (int i = 0; i < count; i++) {
            allIds[i] = photos.get(i).id;
            allTitles[i] = photos.get(i).title;
        }

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(gradient(0xff2c3e68, 0xff11182d, 0));

        TextView badge = label("", 11, Color.WHITE, true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(box(0xb410182c, 12));

        TextView prevBtn = carouselArrow("‹");
        TextView nextBtn = carouselArrow("›");

        LinearLayout dotsRow = new LinearLayout(this);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER_VERTICAL);
        dotsRow.setPadding(dp(7), dp(5), dp(7), dp(5));
        dotsRow.setBackground(box(0x6610182c, 10));
        View[] dots = new View[count];
        int dotSize = count > 10 ? dp(4) : dp(5);
        int dotGap = count > 10 ? dp(3) : dp(4);
        for (int i = 0; i < count; i++) {
            View dot = new View(this);
            LinearLayout.LayoutParams dpParams = new LinearLayout.LayoutParams(dotSize, dotSize);
            if (i > 0) dpParams.setMarginStart(dotGap);
            dotsRow.addView(dot, dpParams);
            dots[i] = dot;
        }

        TextView titleView = label("", 15, theme.ink, true);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        TextView metaView = label("", 12, theme.muted, false);

        Runnable updateUi = () -> {
            int idx = current[0];
            carouselPages.put(message, idx);
            Downloads.Job active = photos.get(idx);
            badge.setText((idx + 1) + " / " + count);
            prevBtn.setVisibility(idx > 0 ? View.VISIBLE : View.GONE);
            nextBtn.setVisibility(idx + 1 < count ? View.VISIBLE : View.GONE);
            titleView.setText(active.title);
            String info = active.platform == null ? "" : active.platform + "  ·  ";
            info += "共 " + count + " 张图片";
            long bytes = Math.max(active.bytes, active.total);
            if (bytes > 0) info += "  ·  当前 " + Formatter.formatShortFileSize(this, bytes);
            metaView.setText(info);
            for (int i = 0; i < count; i++) {
                boolean selected = i == idx;
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) dots[i].getLayoutParams();
                lp.width = selected ? (count > 10 ? dp(10) : dp(13)) : dotSize;
                lp.height = dotSize;
                dots[i].setLayoutParams(lp);
                dots[i].setBackground(box(selected ? Color.WHITE : 0x73ffffff, 4));
            }
        };

        CarouselPager pager = new CarouselPager(this, width, count, current, updateUi);
        LinearLayout slides = new LinearLayout(this);
        slides.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < count; i++) {
            final int index = i;
            Downloads.Job job = photos.get(i);
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription("查看图片 " + job.title);
            Uri uri = downloads.manager.getUriForDownloadedFile(job.id);
            VideoPreviews.display(this, uri, image, null);
            image.setOnClickListener(view -> startActivity(
                    PhotoViewerActivity.intent(this, allIds, allTitles, index)));
            slides.addView(image, new LinearLayout.LayoutParams(width, height));
        }
        pager.addView(slides, new FrameLayout.LayoutParams(-2, height));
        stage.addView(pager, new FrameLayout.LayoutParams(-1, height));

        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        badgeParams.setMargins(0, dp(9), dp(9), 0);
        stage.addView(badge, badgeParams);

        FrameLayout.LayoutParams prevParams = new FrameLayout.LayoutParams(dp(30), dp(30),
                Gravity.CENTER_VERTICAL | Gravity.START);
        prevParams.setMarginStart(dp(8));
        prevBtn.setOnClickListener(v -> pager.goTo(current[0] - 1));
        stage.addView(prevBtn, prevParams);

        FrameLayout.LayoutParams nextParams = new FrameLayout.LayoutParams(dp(30), dp(30),
                Gravity.CENTER_VERTICAL | Gravity.END);
        nextParams.setMarginEnd(dp(8));
        nextBtn.setOnClickListener(v -> pager.goTo(current[0] + 1));
        stage.addView(nextBtn, nextParams);

        FrameLayout.LayoutParams dotsParams = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dotsParams.bottomMargin = dp(9);
        stage.addView(dotsRow, dotsParams);

        card.addView(stage, new LinearLayout.LayoutParams(-1, height));

        LinearLayout details = column();
        details.setPadding(dp(13), dp(11), dp(13), dp(9));
        details.addView(titleView);
        add(details, metaView, 5);
        card.addView(details);
        divider(card);

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(13), 0, dp(5), 0);
        ChatIcon check = new ChatIcon(ChatIcon.Shape.CHECK, theme.green);
        check.setBounds(0, 0, dp(14), dp(14));
        TextView saved = label("已保存 " + count + " 张", 12, theme.green, true);
        saved.setCompoundDrawablePadding(dp(5));
        saved.setCompoundDrawablesRelative(check, null, null, null);
        footer.addView(saved, new LinearLayout.LayoutParams(0, -2, 1f));
        Button external = button("其他应用", Color.TRANSPARENT);
        external.setOnClickListener(view -> externalViewer(photos.get(current[0]).id));
        footer.addView(external, new LinearLayout.LayoutParams(-2, dp(46)));
        Button share = button("分享当前", Color.TRANSPARENT);
        share.setTextColor(theme.pink);
        ChatIcon shareIcon = new ChatIcon(ChatIcon.Shape.SHARE, theme.pink);
        shareIcon.setBounds(0, 0, dp(15), dp(15));
        share.setCompoundDrawablePadding(dp(5));
        share.setCompoundDrawablesRelative(shareIcon, null, null, null);
        share.setOnClickListener(view -> shareFile(photos.get(current[0]).id));
        footer.addView(share, new LinearLayout.LayoutParams(-2, dp(46)));
        card.addView(footer);

        updateUi.run();
        if (current[0] > 0) pager.post(() -> pager.scrollTo(current[0] * width, 0));
        return card;
    }

    private TextView carouselArrow(String symbol) {
        TextView arrow = label(symbol, 18, Color.WHITE, true);
        arrow.setGravity(Gravity.CENTER);
        arrow.setBackground(box(0x7a10182c, 15));
        return arrow;
    }

    private void showPhoto(Downloads.Job job, Uri uri) {
        if (uri == null) {
            Toast.makeText(this, "找不到图片文件", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(PhotoViewerActivity.intent(this, new long[] {job.id}, new String[] {job.title}, 0));
    }

    private void addRetry(LinearLayout card, Downloads.Message message) {
        if (Links.fromShare(message.text) == null) return;
        addAction(card, retryButton(message));
    }

    private Button retryButton(Downloads.Message message) {
        Button retry = button("重新发送", theme.inputBg);
        retry.setOnClickListener(view -> {
            if (!downloads.send(message.text)) {
                Toast.makeText(this, "请等当前链接解析完成", Toast.LENGTH_SHORT).show();
            }
        });
        return retry;
    }

    private void addAction(LinearLayout card, Button action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(42));
        params.topMargin = dp(8);
        card.addView(action, params);
    }

    private void confirmCancellation(Downloads.Message message, long id) {
        new AlertDialog.Builder(this).setMessage("取消这个下载任务？")
                .setNegativeButton("继续下载", null)
                .setPositiveButton("取消下载", (dialog, which) -> downloads.cancel(message, id)).show();
    }

    private void externalViewer(long id) {
        Uri uri = downloads.manager.getUriForDownloadedFile(id);
        PlayerActivity.openInAnotherApp(this, uri, downloads.manager.getMimeTypeForDownloadedFile(id));
    }

    private void shareFile(long id) {
        Uri uri = downloads.manager.getUriForDownloadedFile(id);
        if (uri == null) {
            Toast.makeText(this, "文件可能已被移动或删除", Toast.LENGTH_SHORT).show();
            return;
        }
        String mime = downloads.manager.getMimeTypeForDownloadedFile(id);
        if (mime == null) mime = "video/*";
        Intent intent = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newUri(getContentResolver(), "文件", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, "分享文件"));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "请在系统文件应用中打开此文件", Toast.LENGTH_SHORT).show();
        }
    }

    private void bubble(View content, boolean outgoing, boolean media) {
        FrameLayout bubble = new FrameLayout(this);
        if (!media) bubble.setPadding(dp(13), dp(10), dp(13), dp(10));
        bubble.setBackground(outgoing
                ? borderedBox(theme.outgoingBg, theme.outgoingBorder, 16)
                : borderedBox(theme.cardBg, theme.cardBorder, 16));
        bubble.setClipToOutline(media);
        boolean plainText = content instanceof TextView;
        if (plainText) ((TextView) content).setMaxWidth(bubbleWidth(false) - dp(26));
        int width = plainText ? -2 : bubbleWidth(outgoing);
        bubble.addView(content, new FrameLayout.LayoutParams(plainText ? -2 : -1, -2));

        boolean showAvatar = !outgoing && theme.mode == UiTheme.Mode.HOLO_LIGHT;
        if (showAvatar) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            rowLp.topMargin = dp(10);
            View av = avatarBadge(28, false);
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            avLp.topMargin = dp(2);
            avLp.setMarginEnd(dp(8));
            row.addView(av, avLp);
            row.addView(bubble, new LinearLayout.LayoutParams(width, -2));
            conversation.addView(row, rowLp);
            return;
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        params.gravity = outgoing ? Gravity.END : Gravity.START;
        params.topMargin = dp(outgoing ? 14 : 9);
        if (outgoing) params.setMarginStart(dp(24));
        else params.setMarginEnd(dp(20));
        conversation.addView(bubble, params);
    }

    private int bubbleWidth(boolean outgoing) {
        int screen = getResources().getDisplayMetrics().widthPixels;
        int extra = !outgoing && theme.mode == UiTheme.Mode.HOLO_LIGHT ? dp(36) : 0;
        return Math.min(screen - dp(outgoing ? 58 : 48) - extra, dp(348));
    }

    private TextView messageText(String text, int color) {
        TextView message = label(text, 14, color, false);
        message.setTextIsSelectable(true);
        return message;
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setIncludeFontPadding(false);
        label.setLineSpacing(dp(2), 1f);
        if (bold) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }

    private Button button(String text, int background) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTextColor(theme.accent);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setPadding(dp(11), 0, dp(11), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        button.setBackground(ripple(background, 12));
        return button;
    }

    private Button pillButton(String text, int bg, int border, int fg) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(12);
        button.setTextColor(fg);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                borderedBox(bg, border, 12), box(Color.WHITE, 12)));
        return button;
    }

    private ImageView icon(ChatIcon.Shape shape, int color, int size) {
        ImageView view = new ImageView(this);
        int inset = dp((shape == ChatIcon.Shape.DOWNLOAD ? 42 : 46) - size) / 2;
        view.setPadding(inset, inset, inset, inset);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageDrawable(new ChatIcon(shape, color));
        return view;
    }

    private void divider(LinearLayout layout) {
        View rule = new View(this);
        rule.setBackgroundColor(theme.divider);
        layout.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private GradientDrawable box(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private GradientDrawable borderedBox(int color, int stroke, int radius) {
        GradientDrawable drawable = box(color, radius);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private GradientDrawable gradient(int start, int end, int radius) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {start, end});
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(theme.dark ? 0x263ae8ff : 0x1f0095b8),
                box(color, radius), box(Color.WHITE, radius));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class CarouselPager extends HorizontalScrollView {
        private final int pageWidth;
        private final int count;
        private final int[] current;
        private final Runnable onChanged;
        private float downX;
        private boolean flung;

        CarouselPager(android.content.Context context, int pageWidth, int count,
                      int[] current, Runnable onChanged) {
            super(context);
            this.pageWidth = pageWidth;
            this.count = count;
            this.current = current;
            this.onChanged = onChanged;
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
        }

        void goTo(int index) {
            int clamped = Math.max(0, Math.min(count - 1, index));
            current[0] = clamped;
            smoothScrollTo(clamped * pageWidth, 0);
            onChanged.run();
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
                snap(ev.getX() - downX);
            }
            return handled;
        }

        @Override
        public void fling(int velocityX) {
            flung = true;
            if (Math.abs(velocityX) > 350) {
                goTo(current[0] + (velocityX > 0 ? 1 : -1));
            } else {
                snap(0f);
            }
        }

        private void snap(float dragDelta) {
            int target = Math.round((float) getScrollX() / pageWidth);
            if (target == current[0] && Math.abs(dragDelta) > pageWidth * 0.2f) {
                target = current[0] + (dragDelta < 0 ? 1 : -1);
            }
            goTo(target);
        }
    }
}
