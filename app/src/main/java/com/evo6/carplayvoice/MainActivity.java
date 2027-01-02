package com.evo6.carplayvoice;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.evo6.carplayvoice.core.DiagReset;
import com.evo6.carplayvoice.core.Engine;
import com.evo6.carplayvoice.core.HuShell;
import com.evo6.carplayvoice.core.Patch;
import com.jcraft.jsch.JSchException;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements Engine.Ui {

    private static final int REQ_EXPORT = 11, REQ_RESTORE_FILE = 12, REQ_IMPORT_KEY = 13;
    // NBT EVO 헤드유닛의 커뮤니티 공개 기본 root 비밀번호(원본 CarPlayVoicePatcher·관련 오픈 도구들에
    // 그대로 들어 있는 값). 본인 차량 접속용 기본값으로 미리 채워 둔다. 다른 값이면 칸에서 바꾸면 됨.
    static final String DEFAULT_HU_PW = "ts&SK412";
    static final String ORIGINAL_URL = "https://github.com/PirouetteFlip/bmw-evo-id6-carplay-no-destination-voice";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Button> actions = new ArrayList<>();
    private Engine engine;
    private SshKeys keys;
    private TextView keyInfo;
    private SharedPreferences prefs;
    private volatile boolean busy;
    private volatile String lastError;   // 직전 작업 실패 사유(성공이면 null)
    // 초보용(대화형)/전문가용 전환
    private boolean chatMode = true;
    private boolean testMode;
    private Button tabBeg, tabExp, tabTest;
    private LinearLayout chatArea, chatView, choicesRow;
    private ScrollView chatScroll;
    private View expertView, expertTabs;
    private TextView[] stepChips;

    private TextView status, logView, progLabel, modeHelp, netInfo, diagView;
    private ScrollView logScroll;
    private ProgressBar progBar;
    private CheckBox ackRisk, ackPark, usbBackup;
    private RadioGroup modeGroup;
    private EditText host, port, user, pass, extra;
    private final List<View> pages = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private final StringBuilder logText = new StringBuilder();
    private final SimpleDateFormat ts = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        File dir = getExternalFilesDir("backups");
        if (dir == null) dir = new File(getFilesDir(), "backups");
        engine = new Engine(this, dir);
        keys = new SshKeys(new File(getFilesDir(), "ssh"));
        setContentView(buildUi());
        loadPrefs();
        showPage(0);
        log("MINI 카플레이 안심주행 패치 v" + BuildConfig.VERSION_NAME + " 시작");
        log("백업 폴더: " + dir.getAbsolutePath());
        checkAppUpdate(false);
        Runnable askNotify = () -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
        };
        if (b == null) {   // 부팅화면(앱과 같은 어두운 남색 + 빨간 Musthav 붓글씨가 써짐) — 화면 회전 등으로 다시 만들 때는 생략
            SplashView splash = new SplashView(this);
            splash.setOnDone(askNotify);   // 알림 권한 묻는 창은 부팅화면이 끝난 뒤에
            addContentView(splash, new android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            splash.start();
        } else {
            askNotify.run();
        }
    }

    @Override
    public void onBackPressed() {
        if (busy) { toast("작업이 끝날 때까지 기다려 주세요."); return; }
        new AlertDialog.Builder(this).setMessage("헤드유닛 연결을 끊고 앱을 닫을까요?")
                .setPositiveButton("예", (d, w) -> finish()).setNegativeButton("아니오", null).show();
    }

    @Override
    protected void onDestroy() {
        savePrefs();
        worker.execute(() -> engine.detach());
        worker.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI 구성

    // 다크 네이비 + 청록 포인트 팔레트
    static final int BG = 0xFF0E1420, CARD = 0xFF1A2231, FIELD = 0xFF232C3D, LINE = 0xFF2B3649,
            ACCENT = 0xFF4A86F7, ONACC = 0xFFFFFFFF, TEXT = 0xFFE7ECF4, DIM = 0xFF95A3BA,
            OKC = 0xFF1E8E3E, BADC = 0xFFD32F2F, WARNC = 0xFFE8A33D;

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    /** 눌렀다는 게 보이게: 누른 자리에서 물결이 퍼지고(배경을 바꿔도 남도록 앞쪽에), 진동 한 번. */
    private void pressFx(View v, boolean dark) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF); mask.setCornerRadius(dp(10));
        v.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(dark ? 0x40000000 : 0x55FFFFFF), null, mask));
        v.setHapticFeedbackEnabled(true);
    }
    private void haptic(View v) { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); }

    /** 작업을 시작시킨 버튼과 원래 글자(작업이 끝나면 되돌림). */
    private Button pressedBtn;
    private CharSequence pressedText;

    private GradientDrawable round(int fill, int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void tint(android.widget.CompoundButton cb) {
        cb.setTextColor(TEXT);
        cb.setTextSize(14);
        cb.setButtonTintList(ColorStateList.valueOf(ACCENT));
        cb.setPadding(dp(6), dp(6), 0, dp(6));
    }

    private View buildUi() {
        int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // 헤더: 제목 + 부제
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(8));
        // 제목 줄: 왼쪽 제목/부제/크레딧, 오른쪽 '업데이트 확인' 버튼
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("MINI 카플레이 안심주행 패치");
        title.setTextColor(TEXT); title.setTextSize(18); title.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sub = new TextView(this);
        sub.setText("NBT EVO ID6");
        sub.setTextColor(ACCENT); sub.setTextSize(12); sub.setTypeface(Typeface.DEFAULT_BOLD);
        TextView credit = new TextView(this);
        credit.setText("Made by 'I Love Mini' Musthav");
        credit.setTextColor(DIM); credit.setTextSize(11);
        titleCol.addView(title); titleCol.addView(sub); titleCol.addView(credit);
        titleRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabBeg = modeTabBtn("초보용", true);
        tabExp = modeTabBtn("전문가용", false);
        titleRow.addView(tabBeg);
        View tg = new View(this); titleRow.addView(tg, new LinearLayout.LayoutParams(dp(4), dp(1)));
        titleRow.addView(tabExp);
        View tg2 = new View(this); titleRow.addView(tg2, new LinearLayout.LayoutParams(dp(8), dp(1)));
        Button hdrUpd = new Button(this);
        hdrUpd.setText("업데이트 확인"); hdrUpd.setAllCaps(false);
        hdrUpd.setTextSize(12); hdrUpd.setTypeface(Typeface.DEFAULT_BOLD);
        hdrUpd.setStateListAnimator(null);
        hdrUpd.setTextColor(TEXT); hdrUpd.setBackground(round(FIELD, LINE, 10));
        hdrUpd.setMinWidth(0); hdrUpd.setMinimumWidth(0); hdrUpd.setMinHeight(0); hdrUpd.setMinimumHeight(0);
        hdrUpd.setPadding(dp(12), dp(8), dp(12), dp(8));
        pressFx(hdrUpd, false);
        hdrUpd.setOnClickListener(v -> { haptic(v); log("앱 업데이트 확인 중…"); checkAppUpdate(true); });
        titleRow.addView(hdrUpd);
        header.addView(titleRow);
        root.addView(header);

        // 새 앱 버전 알림 (있을 때만 보임)
        updateBox = new LinearLayout(this);
        updateBox.setOrientation(LinearLayout.VERTICAL);
        updateBox.setBackground(round(CARD, OKC, 14));
        updateBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        updateText = new TextView(this);
        updateText.setTextColor(TEXT);
        updateText.setTextSize(14);
        updateBox.addView(updateText);
        action(updateBox, "지금 업데이트", v -> onAppUpdate());
        updateBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ulp.setMargins(dp(12), 0, dp(12), dp(8));
        root.addView(updateBox, ulp);

        // 연결 상태 바 (전체 폭, 초록/빨강)
        status = new TextView(this);
        status.setTextSize(15);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.setMargins(dp(12), 0, dp(12), dp(8));
        root.addView(status, slp);
        setConnected(false);

        // 탭 (알약형)
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setPadding(dp(12), 0, dp(12), dp(4));
        String[] names = {"1 연결", "2 진단", "3 패치", "4 마무리", "↺ 복원·도구"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(14);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(9), dp(16), dp(9));
            pressFx(t, false);
            t.setOnClickListener(v -> { haptic(v); showPage(idx); });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            tlp.rightMargin = dp(6);
            tabRow.addView(t, tlp);
            tabs.add(t);
        }
        hs.addView(tabRow);
        expertTabs = hs;
        root.addView(hs);

        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);  // 직접 그린 파란 스크롤바를 상시 표시한다
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setPadding(dp(12), dp(8), dp(12), dp(12));
        holder.addView(pageConnect());
        holder.addView(pageDiagnose());
        holder.addView(pagePatch());
        holder.addView(pageFinish());
        holder.addView(pageRestore());
        sv.addView(holder);
        // 오른쪽에 상시 표시되는 파란 스크롤바(네이티브 스크롤바가 기기에 따라 사라지는 문제 대응)
        android.widget.FrameLayout svWrap = new android.widget.FrameLayout(this);
        svWrap.addView(sv, new android.widget.FrameLayout.LayoutParams(MATCH, MATCH));
        final View bar = new View(this) {
            private final android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            { setWillNotDraw(false); }
            @Override protected void onDraw(android.graphics.Canvas c) {
                View content = sv.getChildAt(0);
                int range = content == null ? 0 : content.getHeight();
                int extent = sv.getHeight();
                int offset = sv.getScrollY();
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                float r = w / 2f;
                pt.setColor(0x33FFFFFF);               // 트랙(옅은 흰색)
                c.drawRoundRect(0, 0, w, h, r, r, pt);
                if (range <= extent) return;           // 스크롤할 내용이 없으면 thumb 없음
                float thumbH = Math.max(h * (float) extent / range, dp(28));
                float frac = offset / (float) (range - extent);
                if (frac < 0) frac = 0; else if (frac > 1) frac = 1;
                float y = (h - thumbH) * frac;
                pt.setColor(ACCENT);                   // thumb(파란색)
                c.drawRoundRect(0, y, w, y + thumbH, r, r, pt);
            }
        };
        android.widget.FrameLayout.LayoutParams blp = new android.widget.FrameLayout.LayoutParams(dp(6), MATCH);
        blp.gravity = Gravity.END;
        blp.setMargins(0, dp(4), dp(2), dp(4));
        svWrap.addView(bar, blp);
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> bar.invalidate());
        sv.getViewTreeObserver().addOnGlobalLayoutListener(() -> bar.invalidate());
        expertView = svWrap;
        root.addView(svWrap, new LinearLayout.LayoutParams(MATCH, 0, 3f));
        chatView = buildChatView();
        root.addView(chatView, new LinearLayout.LayoutParams(MATCH, 0, 3f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(16), dp(8), dp(16), dp(10));
        LinearLayout pr = new LinearLayout(this);
        pr.setGravity(Gravity.CENTER_VERTICAL);
        progLabel = new TextView(this);
        progLabel.setText("대기");
        progLabel.setTextSize(13);
        progLabel.setTextColor(DIM);
        pr.addView(progLabel, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView copy = new TextView(this);
        copy.setText("로그 복사");
        copy.setTextColor(TEXT);
        copy.setTextSize(13);
        copy.setTypeface(Typeface.DEFAULT_BOLD);
        copy.setPadding(dp(14), dp(7), dp(14), dp(7));
        copy.setBackground(round(FIELD, LINE, 8));
        pressFx(copy, false);
        copy.setOnClickListener(v -> {
            haptic(v);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("log", logText.toString()));
            toast("로그를 복사했습니다.");
        });
        pr.addView(copy);
        bottom.addView(pr);
        progBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progBar.setMax(1000);
        progBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(MATCH, WRAP);
        pblp.topMargin = dp(6);
        bottom.addView(progBar, pblp);
        logScroll = new ScrollView(this);
        logScroll.setBackground(round(0xFF0A0F18, LINE, 10));
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(12);
        logView.setTextColor(TEXT);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        lslp.topMargin = dp(8);
        bottom.addView(logScroll, lslp);
        root.addView(bottom, new LinearLayout.LayoutParams(MATCH, 0, 2f));
        setChatMode(true);   // 기본은 초보용(대화형)
        return root;
    }

    private LinearLayout page() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(round(CARD, LINE, 14));
        p.setPadding(dp(18), dp(16), dp(18), dp(16));
        pages.add(p);
        return p;
    }

    /** 여러 카드를 담는 투명 세로 컨테이너(한 탭 = 여러 블록). */
    private LinearLayout pageBox() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        pages.add(p);
        return p;
    }

    /** 컨테이너 안에 둥근 카드 블록 하나를 추가하고 반환. */
    private LinearLayout card(LinearLayout box) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, LINE, 14));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        box.addView(c, lp);
        return c;
    }

    private TextView text(LinearLayout p, String s, int sizeSp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        // 큰 글씨=제목(흰색), 작은 글씨=설명(흐린 회색)
        t.setTextColor(bold && sizeSp >= 16 ? TEXT : DIM);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(bold && sizeSp >= 16 ? 10 : 4), 0, dp(6));
        p.addView(t);
        return t;
    }

    private EditText field(LinearLayout p, String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setTextSize(15);
        e.setBackground(round(FIELD, LINE, 9));
        e.setPadding(dp(12), dp(11), dp(12), dp(11));
        // setSingleLine 이 비밀번호 마스킹을 풀어버리는 안드로이드 버그가 있어, 암호 칸은 변환을 직접 건다.
        if ((type & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0
                || (type & InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0) {
            e.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        p.addView(e, lp);
        return e;
    }

    private Button action(LinearLayout p, String label, View.OnClickListener l) {
        boolean horiz = p.getOrientation() == LinearLayout.HORIZONTAL;
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(horiz ? 13 : 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        // 가로줄 버튼 = 보조(회색), 세로 전체폭 버튼 = 주요(파랑)
        b.setTextColor(horiz ? TEXT : ONACC);
        b.setBackground(horiz ? round(FIELD, LINE, 10) : round(ACCENT, 0, 10));
        pressFx(b, false);
        b.setOnClickListener(v -> {
            haptic(v);
            boolean wasBusy = busy;
            l.onClick(v);
            if (!wasBusy && busy && pressedBtn == null) {   // 작업이 시작됐으면 끝날 때까지 버튼 글자에 "⏳ … 중"
                pressedBtn = (Button) v;
                pressedText = ((Button) v).getText();
                ((Button) v).setText("⏳ " + pressedText + " 중…");
            }
        });
        LinearLayout.LayoutParams lp = horiz
                ? new LinearLayout.LayoutParams(0, dp(48), 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.topMargin = dp(horiz ? 4 : 12);
        if (horiz) lp.rightMargin = dp(8);
        p.addView(b, lp);
        actions.add(b);
        return b;
    }

    private View pageConnect() {
        LinearLayout box = pageBox();

        // 블록 1: 시작 전 확인
        LinearLayout c1 = card(box);
        text(c1, "시작 전 확인", 18, true);
        TextView w = text(c1, "SSH는 다른 도구로 미리 열어둔 상태여야 합니다.", 14, false);
        w.setTextColor(WARNC);
        ackRisk = new CheckBox(this);
        ackRisk.setText("이 작업은 헤드유닛 고장의 위험이 있고, 작업의 책임은 본인에게 있습니다.");
        tint(ackRisk);
        c1.addView(ackRisk);
        ackPark = new CheckBox(this);
        ackPark.setText("차량은 정차 상태에서 시동이 걸려 있어야 합니다.");
        tint(ackPark);
        c1.addView(ackPark);

        // 블록 2: 헤드유닛 연결 방식
        LinearLayout c2 = card(box);
        text(c2, "헤드유닛 연결", 18, true);
        modeGroup = new RadioGroup(this);
        String[] modes = {"유선 · USB-이더넷 어댑터 + OBD-ENET 케이블", "무선 · Wi-Fi OBD(ENET) 어댑터", "휴대폰 기본 네트워크 (주소 직접 지정)"};
        for (int i = 0; i < modes.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(1000 + i);
            rb.setText(modes[i]);
            tint(rb);
            modeGroup.addView(rb);
        }
        modeGroup.setOnCheckedChangeListener((g, id) -> updateModeHelp());
        c2.addView(modeGroup);
        modeHelp = text(c2, "", 13, false);

        // 블록 3: 접속 정보 + 연결 버튼
        LinearLayout c3 = card(box);
        text(c3, "접속 정보", 18, true);
        host = field(c3, "헤드유닛 IP (비우면 자동 검색)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        port = field(c3, "포트 (기본 22)", InputType.TYPE_CLASS_NUMBER);
        user = field(c3, "계정 (예: root)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pass = field(c3, "비밀번호", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        extra = field(c3, "추가 검색 대역 (선택, 예: 192.168.16.)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(16);
        c3.addView(row, rlp);
        action(row, "연결", v -> connect(false));
        action(row, "자동 검색", v -> connect(true));
        action(row, "연결 끊기", v -> run("연결 끊기", () -> { engine.detach(); log("연결을 끊었습니다."); }));
        netInfo = text(c3, "", 13, false);

        // 블록 4: SSH 키 (선택)
        LinearLayout c4 = card(box);
        text(c4, "SSH 키 (선택)", 18, true);
        text(c4, "SSH를 연 도구에 따라 헤드유닛이 비밀번호 대신 키로만 로그인을 받을 수 있습니다. "
                + "그럴 때는 아래 '앱 공개키 복사'로 이 앱의 공개키를 헤드유닛에 등록하거나, 가지고 있는 개인키 파일을 가져오세요. "
                + "키가 있으면 키 로그인을 먼저 시도하고, 안 되면 비밀번호로 시도합니다.", 13, false);
        LinearLayout krow = new LinearLayout(this);
        krow.setOrientation(LinearLayout.HORIZONTAL);
        c4.addView(krow);
        action(krow, "앱 공개키 복사", v -> run("공개키", () -> {
            String pk = keys.appPublicKey();
            main.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("pubkey", pk));
                toast("공개키를 복사했습니다.");
                updateKeyInfo();
            });
            log("앱 공개키(헤드유닛 authorized_keys에 한 줄로 등록):\n" + pk);
        }));
        action(krow, "개인키 가져오기…", v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_KEY);
        });
        action(krow, "가져온 키 삭제", v -> { keys.deleteUser(); updateKeyInfo(); toast("가져온 키를 삭제했습니다."); });
        keyInfo = text(c4, "", 13, false);
        updateKeyInfo();

        TextView about = text(c4, "패치 방법 원문: PirouetteFlip — " + ORIGINAL_URL + "\n"
                + "원문 라이선스: CC BY-NC-SA 4.0 · 이 앱도 같은 조건(비상업적 이용, 출처 표기, 동일 조건 공유)으로 배포됩니다.", 12, false);
        about.setTextColor(Color.GRAY);
        about.setPadding(0, dp(16), 0, 0);
        return box;
    }

    private View pageDiagnose() {
        LinearLayout p = page();
        text(p, "지원 여부 진단", 18, true);
        text(p, "패치 파일을 휴대폰으로 받아 차량과의 위치를 확인 합니다.", 14, false);
        text(p, "패치 대상을 못찾았을 경우 백업파일을 저장해서 카페에 올려주세요.", 13, false);
        action(p, "진단 시작", v -> run("진단", () -> {
            Patch.Analysis a = engine.diagnose();
            main.post(() -> diagView.setText(a.describe()));
        }));
        action(p, "백업 내보내기 (다운로드 폴더 등)", v -> exportBackup());
        text(p, "앱을 지우면 앱 폴더의 백업도 함께 지워집니다. 내보내기로 따로 보관해 두세요.", 13, false);
        diagView = text(p, "아직 진단하지 않았습니다", 14, true);
        return p;
    }

    private View pagePatch() {
        LinearLayout p = page();
        text(p, "안심주행 패치 적용", 18, true);
        text(p, "패치파일을 적용합니다. 적용중 검증 실패시 적용이 중단될 수 있습니다. "
                + "검증 완료 후 패치파일이 적용되며, 적용을 시작한 후에는 연결이 끊겨도 완료 됩니다.", 14, false);
        usbBackup = new CheckBox(this);
        usbBackup.setText("USB에도 원본을 백업합니다 (/fs/usb0)");
        tint(usbBackup);
        p.addView(usbBackup);
        text(p, "백업용 USB(8MB 이상 여유, 쓰기 가능)를 차량 USB 포트에 꽂아 두세요.", 13, false);
        action(p, "패치 적용", v -> {
            if (!acked()) return;
            confirmThen("헤드유닛의 Connectivity를 패치합니다.\n작업이 끝날 때까지 앱을 닫거나 연결을 끊지 마세요.\n\n진행할까요?",
                    () -> run("패치", () -> {
                        engine.patch(usbBackup.isChecked());
                        main.post(() -> new AlertDialog.Builder(this).setTitle("패치 완료")
                                .setMessage("패치가 끝났고 패치 지점(NOP)·크기를 확인했습니다.\n'4 마무리'에서 정차 상태로 헤드유닛을 재부팅해 주세요.\n\n"
                                        + "재부팅하면 SSH가 다시 닫힐 수 있습니다. 문제가 생기면 SSH를 다시 열고 '복원'을 쓰세요.")
                                .setPositiveButton("확인", null).show());
                    }));
        });
        return p;
    }

    private View pageFinish() {
        LinearLayout box = pageBox();

        // 블록 1: 적용 확인
        LinearLayout c1 = card(box);
        text(c1, "적용 확인", 18, true);
        text(c1, "헤드유닛 재부팅 전 적용상태를 확인 합니다", 14, false);
        action(c1, "패치 상태 확인", v -> run("상태 확인", () -> engine.status()));
        text(c1, "재부팅 후 안내음 로그를 확인하고자 하면 눌러주세요", 14, false);
        action(c1, "안내음 로그 보기", v -> run("로그 확인", () -> {
            String t = engine.guidanceLog();
            log(t);
        }));

        // 블록 2: 재부팅
        LinearLayout c2 = card(box);
        text(c2, "재부팅", 18, true);
        action(c2, "헤드유닛 재부팅", v -> rebootHeadUnit());
        return box;
    }

    /** 하나의 재부팅 버튼: SSH 재부팅(유선·WiFi OBD 모두) → 안 되면 ECU 리셋(6801) 폴백. */
    private void rebootHeadUnit() {
        if (!acked()) return;
        confirmThen("헤드유닛을 재시작합니다.\n\n"
                + "· 반드시 주차 상태 · 시동(ACC) ON\n"
                + "· 다른 진단/코딩 도구를 연결하지 마세요\n"
                + "· 화면·내비·오디오·블루투스가 잠깐 끊깁니다\n\n진행할까요?",
            () -> run("재부팅", () -> {
                boolean done = engine.rebootViaSsh(false);  // 1) SSH 재부팅 — 전체 파일 재검증 없이 바로(패치 단계에서 이미 패치 지점을 확인함)
                if (!done) {
                    log("SSH 재부팅이 안 돼 ECU 리셋(6801)을 시도합니다.");
                    done = tryEcuReset(0x01);                   // 2) 진단 포트 ECU 리셋
                }
                final boolean ok = done;
                main.post(() -> {
                    setConnected(false);
                    new AlertDialog.Builder(this).setTitle("재부팅")
                        .setMessage(ok ? "재부팅 명령을 보냈습니다. 헤드유닛이 재시작될 때까지 기다리세요.\n(재부팅 후 SSH는 다시 닫힐 수 있습니다.)"
                                       : "재부팅에 실패했습니다. 유선 ENET으로 연결하거나 잠시 후 다시 시도해 주세요.")
                        .setPositiveButton("확인", null).show();
                });
            }));
    }

    /** 진단 채널(HSFZ 6801)로 UDS ECU 리셋을 보낸다(유선 등 6801이 열린 연결). 보냈/수락됐으면 true. 작업 스레드에서 호출. */
    private boolean tryEcuReset(int sub) throws Exception {
        String ip = host.getText().toString().trim();
        if (ip.isEmpty()) { log("헤드유닛 IP가 비어 ECU 리셋을 건너뜁니다."); return false; }
        Network n = NetTools.find(this, mode());
        step("ECU 리셋 전송 · " + ip + ":" + DiagReset.PORT);
        byte[] resp;
        try (java.net.Socket s = NetTools.open(n, ip, DiagReset.PORT, 6000)) {
            s.setSoTimeout(6000);
            s.getOutputStream().write(DiagReset.ecuResetFrame(sub));
            s.getOutputStream().flush();
            log(String.format("UDS ECUReset 11 %02X → ECU 0x63 전송", sub));
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[256];
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 4000) {
                int r;
                try { r = s.getInputStream().read(buf); }
                catch (java.net.SocketTimeoutException e) { break; }
                if (r < 0) break;
                b.write(buf, 0, r);
                if (b.size() >= 6 && DiagReset.interpret(b.toByteArray()) != DiagReset.Verdict.UNKNOWN) break;
            }
            resp = b.toByteArray();
        } catch (java.net.ConnectException e) {
            log("진단 포트(6801) 연결 불가 — ECU 리셋 건너뜀.");
            return false;
        } catch (java.io.IOException e) {
            log("전송 후 연결이 끊겼습니다(" + e.getMessage() + "). 헤드유닛이 재시작 중일 수 있습니다.");
            return true;
        }
        DiagReset.Verdict v = DiagReset.interpret(resp);
        switch (v) {
            case POSITIVE: log("헤드유닛이 리셋 요청을 수락했습니다."); return true;
            case ACKED: log("요청이 전달됐습니다. 재시작 중일 수 있습니다."); return true;
            case NEGATIVE: log("헤드유닛이 ECU 리셋을 거부했습니다."); return false;
            default: log("ECU 리셋 응답을 확인하지 못했습니다."); return false;
        }
    }

    private View pageRestore() {
        LinearLayout p = page();
        text(p, "원본 복원", 18, true);
        text(p, "복원 전에 현재 파일과 같은 펌웨어인지 비교하며, 복원 후에는 재부팅해 주세요.", 14, false);
        action(p, "차량 내부 백업(Connectivity.orig)으로 복원", v -> { if (acked()) run("복원", () -> engine.restoreFromOrig()); });
        action(p, "앱 백업에서 복원…", v -> { if (acked()) pickAppBackup(); });
        action(p, "파일 선택해 복원…", v -> {
            if (!acked()) return;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_RESTORE_FILE);
        });
        text(p, "SSH가 열리지 않는 상태에서는 이 앱으로 복구할 수 없습니다. 그래서 재부팅은 반드시 검증이 끝난 뒤 정차 상태에서만 하세요.", 13, false);
        text(p, "앱 업데이트", 18, true);
        text(p, "새 버전이 있으면 앱을 열 때 맨 위에 알림이 뜹니다. 여기서 직접 확인할 수도 있습니다(로그인 불필요).", 14, false);
        action(p, "앱 업데이트 확인 (지금 v" + BuildConfig.VERSION_NAME + ")", v -> onAppUpdate());
        return p;
    }

    private void updateKeyInfo() {
        int n = keys.load().size();
        keyInfo.setText(n == 0 ? "등록된 키 없음 (비밀번호로만 로그인)"
                : "로그인에 쓸 키 " + n + "개" + (keys.hasUser() ? " (가져온 키 포함)" : " (앱 키)"));
    }

    private void showPage(int idx) {
        for (int i = 0; i < pages.size(); i++) pages.get(i).setVisibility(i == idx ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.size(); i++) {
            TextView t = tabs.get(i);
            boolean on = i == idx;
            t.setTextColor(on ? ONACC : DIM);
            t.setBackground(round(on ? ACCENT : CARD, on ? 0 : LINE, 18));
        }
    }

    private int mode() {
        int id = modeGroup.getCheckedRadioButtonId();
        return id < 1000 ? NetTools.MODE_ETHERNET : id - 1000;
    }

    private void updateModeHelp() {
        modeHelp.setText("");
    }

    // ------------------------------------------------------------------ 연결

    private void connect(boolean forceScan) {
        if (!acked()) return;
        savePrefs();
        final int m = mode();
        final String h = host.getText().toString().trim();
        final int pt = parsePort();
        final String u = user.getText().toString().trim();
        final String pw = pass.getText().toString();
        final String ex = extra.getText().toString();
        if (m == NetTools.MODE_DEFAULT && h.isEmpty()) { toast("기본 네트워크 모드에서는 헤드유닛 IP를 넣어 주세요."); return; }
        if (u.isEmpty()) { toast("계정을 넣어 주세요."); return; }
        run("연결", () -> {
            engine.detach();
            main.post(() -> setConnected(false));
            Network n = NetTools.find(this, m);
            List<String> wiredFallback = null;
            if (m == NetTools.MODE_ETHERNET && n == null) {
                // 많은 폰이 USB-이더넷을 TRANSPORT_ETHERNET 로 등록하지 않는다(바바리안 SSH 는 멀쩡히 붙음).
                // 그래서 중단하지 않고, Network 객체 없이 직접(커널) 라우팅으로 진행한다 — 링크로컬(169.254)은
                // 어댑터 인터페이스로 라우팅된다. (설치 앱도 같은 방식으로 유선이 동작한다.)
                wiredFallback = NetTools.wiredLinkLocalIps();
                if (!wiredFallback.isEmpty())
                    log("이더넷 Network 객체는 없지만 유선 어댑터 주소 감지(" + String.join(", ", wiredFallback)
                            + ") — 그 대역을 직접 라우팅으로 검색합니다.");
                else
                    log("이더넷이 TRANSPORT_ETHERNET 으로 안 떠서 직접 라우팅으로 시도합니다. 안 되면 '휴대폰 기본 네트워크'로 IP(예: 169.254.199.99 또는 바바리안이 쓰는 192.168.x 주소)를 직접 입력하거나, '추가 검색 대역'에 그 대역을 넣고, 어댑터·케이블·시동(ACC)을 확인하세요.");
            }
            if (m == NetTools.MODE_WIFI && n == null)
                throw new Engine.Abort("Wi-Fi 네트워크를 찾지 못했습니다. 휴대폰을 Wi-Fi OBD 어댑터의 Wi-Fi에 먼저 연결해 주세요.");
            List<String> mine = NetTools.ipv4(this, n);
            if (mine.isEmpty() && wiredFallback != null) mine = wiredFallback;
            String info = (n == null && wiredFallback != null)
                    ? "이더넷(직접 라우팅) · 휴대폰 주소 " + String.join(", ", mine)
                    : n == null ? "기본 네트워크" : (m == NetTools.MODE_WIFI ? "Wi-Fi" : "이더넷") + " · 휴대폰 주소 "
                    + (mine.isEmpty() ? "(주소 없음)" : String.join(", ", mine));
            log(info);
            main.post(() -> netInfo.setText(info));
            int scanTimeout = m == NetTools.MODE_WIFI ? 900 : 400;
            com.jcraft.jsch.SocketFactory sf = NetTools.jsch(n, m == NetTools.MODE_WIFI ? 8000 : 5000);

            List<String> candidates = new ArrayList<>();
            if (!h.isEmpty()) candidates.add(h);
            if (forceScan || h.isEmpty()) {
                List<String> pre = NetTools.prefixes(mine, ex);
                step("HU 검색 중");
                log("검색 대역: " + String.join("0/24, ", pre) + "0/24 · 포트 " + pt);
                java.util.LinkedHashMap<String, NetTools.Host> found = NetTools.scan(n, pre, mine, pt, scanTimeout, (d, t) -> progress("HU 검색 중", d, t));
                if (found.isEmpty()) log("SSH 응답 호스트를 찾지 못했습니다.");
                else {
                    log("SSH 응답 호스트 " + found.size() + "개:");
                    for (java.util.Map.Entry<String, NetTools.Host> e : found.entrySet()) log("  " + e.getKey() + "  " + hostLabel(e.getValue()));
                }
                List<String> hosts = new ArrayList<>(found.keySet());
                hosts.removeAll(candidates);
                // BMW 진단 포트(6801)에도 응답하는 주소(차량 쪽)를 앞에 두어 먼저 로그인 시도한다.
                List<String> car = new ArrayList<>();
                for (String x : hosts) if (found.get(x).bmwDiag && !NetTools.looksLikeOtherDevice(found.get(x).banner)) car.add(x);
                hosts.removeAll(car);
                hosts.addAll(0, car);
                // 원본과 동일: 고르게 하지 않고, 각 노드에 자동 로그인해 보고
                // Connectivity 파일이 있는 노드로 아래 루프가 알아서 연결한다.
                candidates.addAll(hosts);
            }
            if (candidates.isEmpty())
                throw new Engine.Abort("SSH 응답 호스트를 찾지 못했습니다. " + (m == NetTools.MODE_WIFI
                        ? "Wi-Fi 연결, SSH 개방 상태, 어댑터가 헤드유닛까지 전달하는지 확인해 주세요. 어댑터 설명서의 차량 주소 대역을 '추가 검색 대역'에 넣어 볼 수도 있습니다."
                        : "케이블·SSH 개방 상태를 확인해 주세요."));
            boolean sawSsh = false;
            for (String c : candidates) {
                step("SSH 연결 중 · " + c);
                HuShell s;
                try {
                    s = HuShell.connect(c, pt, u, pw, keys.load(), sf, 15000);
                } catch (JSchException e) {
                    log(c + " — " + explain(e));
                    if (isAuth(e)) sawSsh = true;
                    continue;
                }
                sawSsh = true;
                if (s.locate(Patch.LIVE, msg -> log(msg))) {
                    log(c + " — Connectivity 파일 확인" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + ". 이 노드로 연결합니다.");
                    engine.attach(s);
                    main.post(() -> { setConnected(true); host.setText(c); savePrefs(); showPage(1); });
                    log("연결 완료 — '진단'을 누르세요.");
                    return;
                }
                log(c + " — Connectivity 없음(이 노드·hu-jacinto·hu-omap 모두).");
                if (s.locate("/fs/sda0/opt/conn/bin/Connectivity", null)) {
                    log(c + " — /opt/conn/bin 에는 안 보이지만 디스크 원본(/fs/sda0/opt/conn/bin/Connectivity)이 있습니다" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + ".");
                    log("  CarPlay HUD 고급설정(플러그인)이 바꿔 둔 링크가 깨진 상태로 보입니다. 원본은 지워지지 않았습니다. 디스크 원본으로 연결합니다.");
                    engine.attach(s);
                    main.post(() -> { setConnected(true); host.setText(c); savePrefs(); showPage(1); });
                    log("연결 완료 — '진단'을 누르세요.");
                    return;
                }
                if (s.locateDir("/opt/conn/bin")) {
                    log(c + " — /opt/conn/bin 폴더는 있음" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + " → 복원 전용으로 연결합니다.");
                    log("⚠ Connectivity 실행파일이 없습니다(폴더만 있음). 카플레이·블루투스가 안 될 수 있습니다. 패치는 할 수 없고, '↺ 복원·도구'에서 원본 파일로 복원만 가능합니다. 반드시 이 차에서 받은 백업 파일을 쓰세요.");
                    engine.attach(s);
                    main.post(() -> { setConnected(true); host.setText(c); savePrefs(); showPage(4); });
                    return;
                }
                s.close();
            }
            throw new Engine.Abort(sawSsh ? "SSH 노드는 찾았지만 Connectivity 파일이 있는 노드를 찾지 못했습니다. 계정·비밀번호가 맞는지, 고른 기기가 헤드유닛이 맞는지 확인해 주세요."
                    + (m == NetTools.MODE_WIFI ? "\n\n휴대폰이 Wi-Fi OBD 어댑터가 아닌 집·사무실 Wi-Fi에 연결되어 있으면 헤드유닛이 보이지 않습니다." : "")
                    : "SSH 접속에 실패했습니다. 로그를 확인해 주세요.");
        });
    }

    private static String hostLabel(NetTools.Host x) {
        return (x.banner.isEmpty() ? "(식별 문자열 없음)" : x.banner)
                + (x.bmwDiag ? "  · BMW 진단 포트 응답(차량)" : "")
                + (NetTools.looksLikeOtherDevice(x.banner) ? "  · 일반 PC/NAS로 보임" : "");
    }

    private static boolean isAuth(JSchException e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return m.contains("auth");
    }

    private static String explain(JSchException e) {
        String m = String.valueOf(e.getMessage());
        String l = m.toLowerCase(Locale.ROOT);
        if (l.contains("auth")) return "로그인 거절(" + m + "). 이 기기가 헤드유닛이 맞는지 확인해 주세요. 헤드유닛은 보통 계정 root, 비밀번호 없음으로 들어갑니다. "
                + "비밀번호를 넣었다면 비우고 다시 해 보세요. 키로만 받는다면 'SSH 키'에서 앱 공개키를 등록하거나 개인키를 가져오세요.";
        if (l.contains("algorithm negotiation") || l.contains("no matching"))
            return "헤드유닛 SSH 서버의 암호 방식과 맞지 않습니다. 로그 전문을 이슈로 보내 주세요: " + m;
        if (l.contains("timeout") || l.contains("timed out") || l.contains("refused") || l.contains("unreachable"))
            return "SSH가 열려 있는지, IP·케이블·Wi-Fi 연결을 확인해 주세요. (" + m + ")";
        return "SSH 접속 실패: " + m;
    }

    private int parsePort() {
        try { return Integer.parseInt(port.getText().toString().trim()); } catch (NumberFormatException e) { return 22; }
    }

    private boolean wasConnected;  // 접속돼 있다가 끊기면 IP 칸을 비운다(다른 차량에 이전 IP 가 남지 않게)

    private void setConnected(boolean c) {
        if (!c && wasConnected && host != null) host.setText("");
        wasConnected = c;
        status.setText(c ? "연결됨" : "연결 안 됨");
        status.setTextColor(0xFFFFFFFF);
        status.setBackground(round(c ? OKC : BADC, 0, 10)); // 초록 / 빨강 바
    }

    // ------------------------------------------------------------------ 백업 · 복원

    private void exportBackup() {
        File f = engine.lastBackup();
        if (f == null) {
            List<File> all = engine.listBackups();
            if (!all.isEmpty()) f = all.get(all.size() - 1);
        }
        if (f == null) f = engine.lastRaw();  // 미지원 펌웨어: 진단 때 받아온 파일
        if (f == null) { toast("내보낼 파일이 없습니다. 먼저 '진단 시작'을 실행해 주세요."); return; }
        prefs.edit().putString("exportFile", f.getAbsolutePath()).apply();
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, f.getName());
        try { startActivityForResult(i, REQ_EXPORT); } catch (Exception e) { toast("파일 저장 화면을 열 수 없습니다. 앱 폴더의 백업을 이용해 주세요."); }
    }

    private void pickAppBackup() {
        final List<File> all = engine.listBackups();
        if (all.isEmpty()) { toast("앱 폴더에 백업이 없습니다."); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).getName() + String.format(Locale.KOREA, "  (%,d 바이트)", all.get(i).length());
        new AlertDialog.Builder(this).setTitle("복원할 백업 선택 (원본 파일만 가능)")
                .setItems(names, (d, w) -> run("복원", () -> engine.restoreFromBytes(Engine.readFile(all.get(w)), all.get(w).getName())))
                .setNegativeButton("취소", null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_EXPORT) {
            final String path = prefs.getString("exportFile", null);
            if (path == null) return;
            run("저장", () -> {
                byte[] d = Engine.readFile(new File(path));
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new Engine.Abort("저장 위치를 열 수 없습니다");
                    os.write(d);
                }
                byte[] back;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Engine.Abort("저장한 파일을 다시 열 수 없습니다");
                    back = Engine.readAll(in, 64L << 20);
                }
                if (!Patch.sha256(back).equals(Patch.sha256(d))) throw new Engine.Abort("저장한 파일이 원본과 다릅니다: " + uri);
                log("저장 완료(검증됨): " + uri.getLastPathSegment());
            });
        } else if (req == REQ_IMPORT_KEY) {
            run("키 가져오기", () -> {
                byte[] d;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Engine.Abort("파일을 열 수 없습니다");
                    d = Engine.readAll(in, 64 * 1024);
                }
                keys.importUser(d);
                log("개인키를 가져왔습니다. 다음 연결부터 키 로그인을 먼저 시도합니다.");
                main.post(this::updateKeyInfo);
            });
        } else if (req == REQ_RESTORE_FILE) {
            run("파일로 복원", () -> {
                byte[] d;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Engine.Abort("파일을 열 수 없습니다");
                    d = Engine.readAll(in, 64L << 20);
                }
                engine.restoreFromBytes(d, String.valueOf(uri.getLastPathSegment()));
            });
        }
    }

    // ------------------------------------------------------------------ 작업 실행

    // ==================== 초보용(대화형) ====================

    private static final String[] STEP_NAMES = {"준비", "연결", "패치", "마무리"};

    private Button modeTabBtn(String label, boolean chat) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false);
        b.setTextSize(12); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(12), dp(7), dp(12), dp(7));
        pressFx(b, false);
        b.setOnClickListener(v -> { haptic(v); setChatMode(chat); });
        return b;
    }

    private void styleModeTabs() {
        if (tabBeg != null) { tabBeg.setBackground(round(chatMode ? ACCENT : FIELD, chatMode ? 0 : LINE, 10)); tabBeg.setTextColor(chatMode ? ONACC : TEXT); }
        if (tabExp != null) { tabExp.setBackground(round(chatMode ? FIELD : ACCENT, chatMode ? LINE : 0, 10)); tabExp.setTextColor(chatMode ? TEXT : ONACC); }
    }

    private void setChatMode(boolean chat) {
        chatMode = chat;
        styleModeTabs();
        if (chatView != null) chatView.setVisibility(chat ? View.VISIBLE : View.GONE);
        if (expertView != null) expertView.setVisibility(chat ? View.GONE : View.VISIBLE);
        if (expertTabs != null) expertTabs.setVisibility(chat ? View.GONE : View.VISIBLE);
        if (chat && chatArea != null && chatArea.getChildCount() == 0) convStart();
    }

    private LinearLayout buildChatView() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(12), dp(4), dp(12), dp(8));
        // 단계 칩 + 테스트
        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        stepChips = new TextView[STEP_NAMES.length];
        for (int i = 0; i < STEP_NAMES.length; i++) {
            TextView c = new TextView(this);
            c.setText((i + 1) + " " + STEP_NAMES[i]);
            c.setTextSize(12); c.setTypeface(Typeface.DEFAULT_BOLD);
            c.setTextColor(DIM);
            c.setPadding(dp(10), dp(5), dp(10), dp(5));
            stepChips[i] = c;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(4);
            chips.addView(c, clp);
        }
        View sp = new View(this); chips.addView(sp, new LinearLayout.LayoutParams(0, dp(1), 1f));
        tabTest = new Button(this);
        tabTest.setAllCaps(false); tabTest.setTextSize(12); tabTest.setTypeface(Typeface.DEFAULT_BOLD);
        tabTest.setStateListAnimator(null);
        tabTest.setMinWidth(0); tabTest.setMinimumWidth(0); tabTest.setMinHeight(0); tabTest.setMinimumHeight(0);
        tabTest.setPadding(dp(12), dp(6), dp(12), dp(6));
        pressFx(tabTest, false);
        tabTest.setOnClickListener(x -> { haptic(x); toggleTest(); });
        styleTestTab();
        chips.addView(tabTest);
        v.addView(chips, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // 채팅 영역(둥근 카드)
        chatArea = new LinearLayout(this);
        chatArea.setOrientation(LinearLayout.VERTICAL);
        chatArea.setPadding(dp(10), dp(10), dp(10), dp(10));
        chatScroll = new ScrollView(this);
        chatScroll.setBackground(round(CARD, LINE, 16));
        chatScroll.addView(chatArea);
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        calp.topMargin = dp(8);
        v.addView(chatScroll, calp);
        return v;
    }

    private void styleTestTab() {
        if (tabTest == null) return;
        tabTest.setText(testMode ? "테스트 종료" : "🧪 테스트");
        tabTest.setBackground(round(testMode ? WARNC : FIELD, testMode ? 0 : LINE, 10));
        tabTest.setTextColor(testMode ? 0xFF0E1420 : TEXT);
    }

    private void toggleTest() {
        testMode = !testMode;
        styleTestTab();
        log(testMode ? "· 테스트 모드 켜짐 — 실제 차량 연결 없이 연습만 합니다(아무것도 바뀌지 않음)."
                     : "· 테스트 모드 꺼짐 — 이제부터 실제로 동작합니다.");
        if (chatMode && chatArea != null && chatArea.getChildCount() > 0)
            aiSay(testMode ? "테스트 모드를 켰어요. 실제 차량에 연결하지 않고 끝까지 연습할 수 있어요. 아무것도 실제로 바뀌지 않아요."
                           : "테스트 모드를 껐어요. 이제부터는 실제로 동작하니 차량 연결을 확인하세요.");
    }

    private void updateChips(int active) {
        if (stepChips == null) return;
        for (int i = 0; i < stepChips.length; i++) {
            boolean on = i == active, done = i < active;
            stepChips[i].setTextColor(on ? ONACC : done ? OKC : DIM);
            stepChips[i].setBackground(on ? round(ACCENT, 0, 12) : null);
        }
    }

    // ---- 말풍선 엔진 ----

    private void aiSay(String text) { addBubble(text, true); }

    private void addBubble(String text, boolean ai) {
        if (chatArea == null) return;
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(6);
        line.setLayoutParams(llp);
        if (ai) {
            TextView av = new TextView(this);
            av.setText("AI"); av.setTextColor(ONACC); av.setTextSize(10);
            av.setGravity(Gravity.CENTER); av.setTypeface(Typeface.DEFAULT_BOLD);
            android.graphics.drawable.GradientDrawable ag = new android.graphics.drawable.GradientDrawable();
            ag.setShape(android.graphics.drawable.GradientDrawable.OVAL); ag.setColor(ACCENT);
            av.setBackground(ag);
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(26), dp(26));
            al.rightMargin = dp(8); al.topMargin = dp(2);
            line.addView(av, al);
        } else {
            line.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));
        }
        TextView bubble = new TextView(this);
        bubble.setText(text); bubble.setTextColor(ai ? TEXT : ONACC); bubble.setTextSize(13.5f);
        bubble.setPadding(dp(12), dp(10), dp(12), dp(10));
        bubble.setMaxWidth(dp(250));
        bubble.setBackground(round(ai ? 0xFF27405F : ACCENT, 0, 14));
        line.addView(bubble, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        chatArea.addView(line);
        chatScrollToBottom();
    }

    private static final class Choice { final String label; final Runnable act; Choice(String l, Runnable a){label=l;act=a;} }
    private Choice ch(String label, Runnable act) { return new Choice(label, act); }

    private void choices(Choice... cs) {
        if (chatArea == null) return;
        choicesRow = new LinearLayout(this);
        choicesRow.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout box = choicesRow;
        for (final Choice c : cs) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(6);
            line.setLayoutParams(llp);
            line.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));
            TextView b = new TextView(this);
            b.setText(c.label); b.setTextColor(ONACC); b.setTextSize(13.5f); b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(14), dp(11), dp(14), dp(11));
            b.setMaxWidth(dp(270));
            b.setBackground(round(ACCENT, 0, 14));
            pressFx(b, false);
            b.setOnClickListener(v -> {
                haptic(v);
                if (choicesRow == box) { chatArea.removeView(box); choicesRow = null; }
                addBubble(c.label, false);
                c.act.run();
            });
            line.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.addView(line);
        }
        chatArea.addView(box);
        chatScrollToBottom();
    }

    private void chatScrollToBottom() {
        if (chatScroll != null) chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void convRun(Runnable trigger, Runnable onDone) {
        lastError = null;
        trigger.run();
        final android.os.Handler h = new android.os.Handler(getMainLooper());
        h.postDelayed(new Runnable() {
            @Override public void run() { if (busy) h.postDelayed(this, 150); else onDone.run(); }
        }, 350);
    }

    // ---- 대화 흐름 ----

    private void convStart() {
        updateChips(0);
        aiSay("NBT Evo (iDrive 5·6) CarPlay 안심주행 패치예요. 목적지를 넣지 않아도 길안내 음성이 나오게 해드려요. "
                + "이 작업은 헤드유닛 고장 위험이 있고 책임은 본인에게 있어요. 차는 정차한 채로 시동(ACC)을 켜 주세요. (SSH 는 이미 열려 있어야 해요.) 준비됐나요?");
        choices(
                ch("네, 확인했어요", () -> { if (ackRisk != null) ackRisk.setChecked(true); if (ackPark != null) ackPark.setChecked(true); convConnMethod(); }),
                ch("아니요 (닫기)", () -> {})
        );
    }

    private void convConnMethod() {
        updateChips(1);
        aiSay("헤드유닛에 어떻게 연결할까요?");
        choices(
                ch("유선 (USB-이더넷 + ENET)", () -> { if (modeGroup != null) modeGroup.check(1000 + NetTools.MODE_ETHERNET); convConnect(); }),
                ch("무선 (Wi-Fi OBD)", () -> { if (modeGroup != null) modeGroup.check(1000 + NetTools.MODE_WIFI); convConnect(); })
        );
    }

    private void convConnect() {
        if (testMode) {
            aiSay("테스트 모드예요. 실제 차량에는 연결하지 않고 연결된 것처럼 진행해요. 잠깐만요…");
            convRun(() -> run("테스트 연결", () -> { Thread.sleep(500); log("· (테스트) 헤드유닛 탐색…"); log("· (테스트) 연결 성공"); }),
                    () -> { aiSay("연결됐어요 ✓ (테스트)"); convDiagnose(); });
            return;
        }
        if (host != null) host.setText("");
        aiSay("연결할게요. IP·포트·비밀번호는 자동으로 맞춰요. 잠깐만요…");
        convRun(() -> connect(true), () -> {
            if (engine.connected()) { aiSay("연결됐어요 ✓"); convDiagnose(); }
            else { aiSay("연결이 안 됐어요" + (lastError != null ? " (" + lastError + ")" : "") + ". 어떻게 할까요?");
                   choices(ch("다시 연결", this::convConnect), ch("연결 방법 다시", this::convConnMethod), ch("닫기", () -> {})); }
        });
    }

    private void convDiagnose() {
        updateChips(2);
        if (testMode) {
            aiSay("헤드유닛 상태를 확인할게요… (테스트)");
            convRun(() -> run("테스트 진단", () -> { Thread.sleep(600); log("· (테스트) Connectivity 분석…"); log("· (테스트) 원본 상태 확인"); }),
                    () -> { aiSay("지금은 원본 상태예요(테스트). 패치하면 목적지 없이도 안내음이 나와요. 패치할까요?");
                            choices(ch("패치할게요", this::convPatch), ch("취소", () -> {})); });
            return;
        }
        aiSay("헤드유닛 상태를 확인할게요…");
        convRun(() -> run("진단", () -> engine.diagnose()), this::convAfterDiagnose);
    }

    private void convAfterDiagnose() {
        if (lastError != null) {
            aiSay("상태를 확인하지 못했어요: " + lastError + ". 다시 해볼까요?");
            choices(ch("다시 확인", this::convDiagnose), ch("연결 다시", this::convConnMethod), ch("닫기", () -> {}));
            return;
        }
        Patch.Analysis a = engine.lastDiagnosis();
        Patch.State st = a != null ? a.state : null;
        if (st == Patch.State.ORIGINAL) {
            aiSay("원본 상태예요. 패치하면 목적지 없이도 안내음이 나와요. 패치할까요? (원본은 자동 백업돼서 언제든 되돌릴 수 있어요.)");
            choices(ch("패치할게요", this::convPatch), ch("취소", () -> {}));
        } else if (st == Patch.State.PATCHED) {
            aiSay("이미 패치돼 있어요. 안내음이 안 나오면 재부팅만 하면 돼요. 어떻게 할까요?");
            choices(ch("재부팅", this::convReboot), ch("원래대로 복원", this::convRestore), ch("닫기", () -> {}));
        } else if (st == Patch.State.WRONG_PATCH) {
            aiSay("이전 버전이 잘못 패치한 파일이에요(안내음이 안 나오는 원인). 먼저 원래대로 복원한 뒤 다시 패치하는 게 좋아요.");
            choices(ch("복원하기", this::convRestore), ch("닫기", () -> {}));
        } else {
            aiSay("이 헤드유닛 펌웨어는 아직 지원하지 않거나 상태를 확정할 수 없어요. 무리하게 건드리지 않을게요.");
            choices(ch("다시 확인", this::convDiagnose), ch("닫기", () -> {}));
        }
    }

    private void convPatch() {
        if (testMode) {
            aiSay("패치할게요. (테스트라 실제로는 아무것도 바뀌지 않아요)");
            convRun(() -> run("테스트 패치", () -> { String[] s = {"· (테스트) 백업…","· (테스트) NOP 적용…","· (테스트) 교체…","· (테스트) 확인…"};
                        for (String x : s) { Thread.sleep(500); log(x); } log("✓ (테스트) 패치 완료"); }),
                    () -> { aiSay("패치가 끝났어요! ✓ (테스트) 재부팅하면 적용돼요."); convDone(); });
            return;
        }
        aiSay("패치를 시작할게요. 아래 로그를 봐 주세요…");
        convRun(() -> run("패치", () -> engine.patch(usbBackup != null && usbBackup.isChecked())), () -> {
            if (lastError == null) { aiSay("패치가 끝났어요! ✓ 재부팅하면 적용돼요."); convDone(); }
            else { aiSay("패치 중 멈췄어요: " + lastError); choices(ch("다시 시도", this::convDiagnose), ch("닫기", () -> {})); }
        });
    }

    private void convDone() {
        updateChips(3);
        choices(ch("완료(재부팅)", this::convReboot), ch("복구(문제시)", this::convRestore), ch("프로그램 종료", this::quitApp));
    }

    private void convReboot() {
        if (testMode) {
            aiSay("헤드유닛을 재부팅할게요… (테스트)");
            convRun(() -> run("테스트 재부팅", () -> { Thread.sleep(700); log("· (테스트) 앱 리셋 신호 전송"); }),
                    () -> { aiSay("재부팅을 보냈어요(테스트). 화면이 꺼졌다 돌아오면 끝이에요."); choices(ch("처음으로", this::convReset), ch("프로그램 종료", this::quitApp)); });
            return;
        }
        aiSay("헤드유닛을 재부팅할게요…");
        convRun(() -> run("재부팅", () -> engine.rebootViaSsh(engine.patchStarted)), () -> {
            aiSay(lastError == null ? "재부팅을 보냈어요. 화면이 꺼졌다 돌아오면 끝이에요." : "재부팅에 문제가 있었어요: " + lastError);
            choices(ch("처음으로", this::convReset), ch("프로그램 종료", this::quitApp));
        });
    }

    private void convRestore() {
        if (testMode) {
            aiSay("원래대로 되돌릴게요… (테스트)");
            convRun(() -> run("테스트 복원", () -> { Thread.sleep(700); log("· (테스트) 원본(.orig) 복원"); }),
                    () -> { aiSay("원본으로 되돌렸어요 ✓ (테스트)"); choices(ch("재부팅", this::convReboot), ch("처음으로", this::convReset)); });
            return;
        }
        aiSay("차량 안에 보관된 원본(.orig)으로 되돌릴게요…");
        convRun(() -> run("복원", () -> engine.restoreFromOrig()), () -> {
            aiSay(lastError == null ? "원본으로 되돌렸어요 ✓ 재부팅하면 반영돼요." : "복원 중 문제가 있었어요: " + lastError);
            choices(ch("재부팅", this::convReboot), ch("처음으로", this::convReset));
        });
    }

    private void convReset() {
        if (chatArea != null) chatArea.removeAllViews();
        choicesRow = null;
        convStart();
    }

    private void quitApp() {
        new AlertDialog.Builder(this).setTitle("종료").setMessage("프로그램을 종료할까요?")
                .setPositiveButton("종료", (d, w) -> { finishAffinity(); System.exit(0); })
                .setNegativeButton("취소", null).show();
    }

    interface Task { void run() throws Exception; }

    private boolean acked() {
        if (!ackRisk.isChecked() || !ackPark.isChecked()) {
            showPage(0);
            toast("'1 연결'의 시작 전 확인 항목을 체크해 주세요.");
            return false;
        }
        return true;
    }

    private void confirmThen(String msg, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(msg).setPositiveButton("예", (d, w) -> yes.run())
                .setNegativeButton("아니오", null).show();
    }

    private void run(final String name, final Task t) {
        if (busy) { toast("다른 작업이 진행 중입니다."); return; }
        busy = true; lastError = null;
        setActionsEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startKeepAlive(true);
        worker.execute(() -> {
            String fail = null;
            boolean disconnected = false;
            try {
                t.run();
            } catch (Engine.Abort e) {
                fail = e.getMessage();
            } catch (HuShell.Disconnected e) {
                fail = e.getMessage() + "\n\n재부팅하지 마시고, 다시 연결한 뒤 '패치 상태 확인'을 눌러 주세요.";
                disconnected = true;
            } catch (Throwable e) {
                fail = "오류: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            final String f = fail;
            lastError = fail;
            final boolean dc = disconnected || !engine.connected();
            main.post(() -> {
                busy = false;
                if (pressedBtn != null) { pressedBtn.setText(pressedText); pressedBtn = null; pressedText = null; }
                setActionsEnabled(true);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                startKeepAlive(false);
                progLabel.setText(f == null ? name + " 완료" : name + " 중단");
                if (dc) setConnected(false);
                if (f != null) {
                    log("중단됨: " + f);
                    new AlertDialog.Builder(this).setTitle(name + " 중단").setMessage(f).setPositiveButton("확인", null).show();
                }
            });
        });
    }

    // ------------------------------------------------------------------ 앱 자체 업데이트 (GitHub 공개 릴리스, 로그인 불필요)

    private static final String ACTION_INSTALL_STATUS = "com.evo6.carplayvoice.INSTALL_STATUS";
    private LinearLayout updateBox;
    private TextView updateText;
    private volatile com.evo6.carplayvoice.core.AppUpdate.Info pendingUpdate;

    /** 새 앱 버전 확인(백그라운드). manual=true 면 결과를 로그에 남긴다. */
    private void checkAppUpdate(final boolean manual) {
        new Thread(() -> {
            try {
                final com.evo6.carplayvoice.core.AppUpdate.Info i = com.evo6.carplayvoice.core.AppUpdate.check(
                        com.evo6.carplayvoice.core.AppUpdate.ANDROID_PREFIX, BuildConfig.VERSION_CODE, ".apk", null);
                if (i == null) {
                    if (manual) log("최신 버전입니다 (v" + BuildConfig.VERSION_NAME + ").");
                    return;
                }
                pendingUpdate = i;
                main.post(() -> {
                    updateText.setText("새 버전 v" + i.version() + " 이 나왔습니다 (지금 v" + BuildConfig.VERSION_NAME
                            + "). '지금 업데이트'를 누르면 바로 받아서 설치합니다.");
                    updateBox.setVisibility(View.VISIBLE);
                });
                log("새 앱 버전 v" + i.version() + " 이 있습니다 — 맨 위 '지금 업데이트'를 누르세요.");
            } catch (Exception e) {
                if (manual) log("업데이트 확인 실패: " + e.getMessage());
            }
        }, "update-check").start();
    }

    private void onAppUpdate() {
        if (busy) { toast("다른 작업이 진행 중입니다."); return; }
        final com.evo6.carplayvoice.core.AppUpdate.Info i = pendingUpdate;
        if (i == null) { log("앱 업데이트 확인 중…"); checkAppUpdate(true); return; }
        if (!getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this).setTitle("처음 한 번만")
                    .setMessage("다음 화면에서 이 앱의 '출처를 알 수 없는 앱 설치'를 허용한 뒤, 돌아와서 '지금 업데이트'를 다시 눌러 주세요.")
                    .setPositiveButton("설정 열기", (d, w) -> startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("취소", null).show();
            return;
        }
        run("앱 업데이트", () -> {
            log("새 버전 v" + i.version() + " 받는 중…");
            byte[] apk = com.evo6.carplayvoice.core.AppUpdate.download(i, this::log);
            File f = new File(getCacheDir(), "update.apk");
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) { os.write(apk); }
            // 받은 파일이 정말 이 앱의 더 높은 버전인지 확인
            android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || !getPackageName().equals(pi.packageName))
                throw new Engine.Abort("받은 파일이 이 앱의 설치 파일이 아닙니다.");
            long vc = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            if (vc <= BuildConfig.VERSION_CODE) throw new Engine.Abort("받은 버전이 지금보다 높지 않습니다.");
            installApk(f);
            log("설치 화면이 뜨면 '업데이트'를 누르세요. 끝나면 새 버전으로 다시 열면 됩니다.");
        });
    }

    /** 안드로이드 PackageInstaller 로 설치(사용자 확인 화면은 시스템이 띄움). */
    private void installApk(File f) throws Exception {
        android.content.pm.PackageInstaller pkgi = getPackageManager().getPackageInstaller();
        android.content.pm.PackageInstaller.SessionParams sp = new android.content.pm.PackageInstaller.SessionParams(
                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(getPackageName());
        int id = pkgi.createSession(sp);
        try (android.content.pm.PackageInstaller.Session s = pkgi.openSession(id)) {
            try (java.io.OutputStream out = s.openWrite("update.apk", 0, f.length());
                 java.io.InputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            Intent cb = new Intent(this, MainActivity.class).setAction(ACTION_INSTALL_STATUS);
            int fl = android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? android.app.PendingIntent.FLAG_MUTABLE : 0);
            android.app.PendingIntent p = android.app.PendingIntent.getActivity(this, 0, cb, fl);
            s.commit(p.getIntentSender());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null || !ACTION_INSTALL_STATUS.equals(intent.getAction())) return;
        int st = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999);
        if (st == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @SuppressWarnings("deprecation")
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(confirm);
            }
        } else if (st == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            log("업데이트 설치 완료.");
        } else {
            log("업데이트가 설치되지 않았습니다: " + intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE)
                    + " (취소했거나, 지금 앱과 서명이 다른 경우입니다)");
        }
    }

    private void setActionsEnabled(boolean e) { for (Button b : actions) b.setEnabled(e); }

    private void startKeepAlive(boolean on) {
        Intent i = new Intent(this, KeepAliveService.class);
        try {
            if (!on) { stopService(i); return; }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception e) {
            // 알림 권한이 없거나 시스템이 막아도 작업은 화면 켜짐 상태로 계속한다
        }
    }

    // ------------------------------------------------------------------ Engine.Ui

    @Override
    public void log(final String line) {
        final String s = ts.format(new Date()) + "  " + line + "\n";
        main.post(() -> {
            logText.append(s);
            logView.append(s);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    @Override
    public void step(final String title) {
        log("▶ " + title);
        main.post(() -> { progLabel.setText(title); progBar.setIndeterminate(true); });
    }

    private long lastProg;

    @Override
    public void progress(final String label, final long done, final long total) {
        long now = System.currentTimeMillis();
        if (now - lastProg < 150 && done < total) return;
        lastProg = now;
        main.post(() -> {
            progBar.setIndeterminate(false);
            progBar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            progLabel.setText(total > 1000 ? String.format(Locale.KOREA, "%s %,d / %,d", label, done, total)
                    : String.format(Locale.KOREA, "%s %d / %d", label, done, total));
        });
    }


    @Override
    public boolean confirm(final String message) {
        final boolean[] r = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        main.post(() -> new AlertDialog.Builder(this).setTitle("주의").setMessage(message).setCancelable(false)
                .setPositiveButton("예", (d, w) -> { r[0] = true; latch.countDown(); })
                .setNegativeButton("아니오", (d, w) -> latch.countDown()).show());
        try { latch.await(); } catch (InterruptedException e) { return false; }
        return r[0];
    }

    // ------------------------------------------------------------------ 설정 저장

    private void loadPrefs() {
        modeGroup.check(1000 + prefs.getInt("mode", NetTools.MODE_WIFI));
        host.setText("");   // IP 는 저장하지 않음: 앱을 열면 항상 빈칸(자동 탐색)
        if (prefs.contains("host")) prefs.edit().remove("host").apply();   // 예전 버전이 저장한 IP 지우기
        port.setText(String.valueOf(prefs.getInt("port", 22)));
        user.setText(prefs.getString("user", "root"));
        pass.setText(prefs.getString("pass", DEFAULT_HU_PW));
        extra.setText(prefs.getString("extra", ""));
        usbBackup.setChecked(prefs.getBoolean("usb", true));
        updateModeHelp();
    }

    private void savePrefs() {
        prefs.edit().putInt("mode", mode()).remove("host")
                .putInt("port", parsePort()).putString("user", user.getText().toString().trim())
                .putString("pass", pass.getText().toString()).putString("extra", extra.getText().toString())
                .putBoolean("usb", usbBackup.isChecked()).apply();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
