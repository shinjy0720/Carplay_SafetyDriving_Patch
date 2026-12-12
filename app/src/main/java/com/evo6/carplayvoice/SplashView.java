package com.evo6.carplayvoice;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * 앱 켜질 때 부팅화면: 앱과 같은 어두운 남색 배경 위에 빨간 "Musthav"(Yellowtail 붓글씨)가 왼쪽부터 손으로 써지듯 나타난 뒤 사라진다.
 * 화면 위에 덮어 두고(addContentView) 끝나면 스스로 빠진다. 누르면 바로 넘어감.
 *   0 ~ 1300 ms  글씨가 왼쪽부터 써짐(붓끝 자리가 살짝 빛남)
 *   ~ 1900 ms    잠깐 멈춤(아래 작은 글씨 "MINI 카플레이 안심주행 패치" 가 떠오름)
 *   ~ 2250 ms    전체가 사라짐
 */
public final class SplashView extends View {
    private static final String WORD = "Musthav";
    private static final int RED = 0xFFE81C2E;
    private static final int TOP = 0xFF1A2231, BOT = 0xFF080C14;   // 배경 위·아래 색(상태바·아래 바도 이 색으로 이어 붙임)
    private static final long WRITE_MS = 1300, HOLD_MS = 600, FADE_MS = 350;

    private final Paint bg = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
            shadow = new Paint(Paint.ANTI_ALIAS_FLAG), sub = new Paint(Paint.ANTI_ALIAS_FLAG), tip = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private final android.graphics.Path clip = new android.graphics.Path();
    private float write;   // 0..1 써진 정도
    private float subA;    // 0..1 아래 글씨
    private ValueAnimator anim;
    private boolean gone;
    private Runnable onDone;
    private int barTop0, barBot0;   // 원래 상태바·아래 바 색(끝나면 되돌림)
    private final AccelerateDecelerateInterpolator ease = new AccelerateDecelerateInterpolator();

    /** 부팅화면이 끝나(사라지)면 부를 일. */
    public void setOnDone(Runnable r) { onDone = r; }

    public SplashView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // 번짐(BlurMaskFilter)은 소프트웨어 그리기에서만
        Typeface tf;
        try { tf = Typeface.createFromAsset(c.getAssets(), "fonts/Yellowtail-Regular.ttf"); }
        catch (Exception e) { tf = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC); }
        for (Paint p : new Paint[]{text, glow, shadow}) p.setTypeface(tf);
        text.setColor(RED);
        glow.setColor(0xFFFF2840);
        shadow.setColor(0xFF050A1E);
        sub.setColor(0xFFB4C8E6);
        sub.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        sub.setLetterSpacing(0.12f);
        tip.setColor(0xFFFFB0B8);
        setClickable(true);
        setOnClickListener(v -> finish());
    }

    /** 액티비티 화면 위에 덮고 시작. */
    public void start() {
        // 부팅화면 동안 위 상태바·아래 내비게이션 바를 배경 위·아래 색에 맞춰 이음(사라질 때 원래 색으로 같이 바뀜)
        android.view.Window win = window();
        if (win != null) {
            barTop0 = win.getStatusBarColor(); barBot0 = win.getNavigationBarColor();
            win.setStatusBarColor(TOP); win.setNavigationBarColor(BOT);
        }
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(WRITE_MS + HOLD_MS + FADE_MS);
        anim.setInterpolator(null);
        anim.addUpdateListener(a -> {
            long t = a.getCurrentPlayTime();
            float w = Math.min(1f, t / (float) WRITE_MS);
            write = ease.getInterpolation(w);
            subA = Math.max(0f, Math.min(1f, (t - WRITE_MS * 0.7f) / 450f));
            float fade = Math.max(0f, (t - WRITE_MS - HOLD_MS) / (float) FADE_MS);
            setAlpha(1f - Math.min(1f, fade));
            if (fade > 0f) bars(Math.min(1f, fade));
            invalidate();
            if (t >= WRITE_MS + HOLD_MS + FADE_MS) finish();
        });
        anim.start();
    }

    private void finish() {
        if (gone) return;
        gone = true;
        if (anim != null) anim.cancel();
        bars(1f);
        ViewGroup p = (ViewGroup) getParent();
        if (p != null) p.removeView(this);
        if (onDone != null) onDone.run();
    }

    /** 화면이 먼저 닫히면(액티비티 종료) 애니메이션만 멈춤 — 끝난 뒤 할 일(팝업 등)은 안 부름. */
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (!gone) {
            gone = true;
            if (anim != null) anim.cancel();
        }
    }

    private android.view.Window window() {
        return getContext() instanceof android.app.Activity ? ((android.app.Activity) getContext()).getWindow() : null;
    }

    /** 바 색: 0 = 부팅화면 색, 1 = 원래 색. */
    private void bars(float f) {
        android.view.Window w = window();
        if (w == null) return;
        android.animation.ArgbEvaluator e = new android.animation.ArgbEvaluator();
        w.setStatusBarColor((Integer) e.evaluate(f, TOP, barTop0));
        w.setNavigationBarColor((Integer) e.evaluate(f, BOT, barBot0));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        bg.setShader(new LinearGradient(0, 0, 0, h, TOP, BOT, Shader.TileMode.CLAMP));
        // 글씨 크기: 화면 폭의 78% 에 맞춤
        float size = h;
        text.setTextSize(size);
        float tw = text.measureText(WORD);
        size = size * (w * 0.78f) / tw;
        size = Math.min(size, h * 0.30f);
        for (Paint p : new Paint[]{text, glow, shadow}) p.setTextSize(size);
        glow.setMaskFilter(new BlurMaskFilter(size * 0.09f, BlurMaskFilter.Blur.NORMAL));
        glow.setAlpha(110);
        shadow.setMaskFilter(new BlurMaskFilter(size * 0.03f, BlurMaskFilter.Blur.NORMAL));
        shadow.setAlpha(150);
        tip.setMaskFilter(new BlurMaskFilter(size * 0.08f, BlurMaskFilter.Blur.NORMAL));
        sub.setTextSize(Math.max(12f, size * 0.12f));
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawRect(0, 0, w, h, bg);
        text.getTextBounds(WORD, 0, WORD.length(), bounds);
        float x = (w - bounds.width()) / 2f - bounds.left;
        float y = h * 0.47f - bounds.exactCenterY();
        // 써지는 효과: 왼쪽부터 글씨 범위를 넓혀 보임(붓글씨가 기울어 있어 끝을 조금 더 줌)
        // 경계는 붓글씨 기울기에 맞춰 비스듬히(위쪽이 오른쪽으로 기움)
        float slant = bounds.height() * 0.35f, top = y + bounds.top - 10, bot = y + bounds.bottom + 10;
        float left = x + bounds.left - 20 - slant, right = x + bounds.right + 20;
        float edge = left + (right - left) * write;
        c.save();
        clip.reset();
        clip.moveTo(0, 0); clip.lineTo(edge + slant, 0); clip.lineTo(edge + slant, top); clip.lineTo(edge, bot);
        clip.lineTo(edge, h); clip.lineTo(0, h); clip.close();
        c.clipPath(clip);
        float off = text.getTextSize() * 0.025f;
        c.drawText(WORD, x + off, y + off * 1.4f, shadow);
        c.drawText(WORD, x, y, glow);
        c.drawText(WORD, x, y, text);
        c.restore();
        if (write > 0f && write < 1f) {   // 붓끝: 써지는 자리에 은은한 빛
            tip.setAlpha((int) (150 * Math.sin(Math.PI * write)));
            float f = 0.75f - 0.35f * write;
            c.drawCircle(edge + slant * (1f - f), y + bounds.top + bounds.height() * f, text.getTextSize() * 0.07f, tip);
        }
        if (subA > 0f) {
            String s = "MINI 카플레이 안심주행 패치";
            sub.setAlpha((int) (200 * subA));
            float sw = sub.measureText(s);
            c.drawText(s, (w - sw) / 2f, y + bounds.bottom + sub.getTextSize() * 2.2f + (1f - subA) * 12f, sub);
        }
    }
}
