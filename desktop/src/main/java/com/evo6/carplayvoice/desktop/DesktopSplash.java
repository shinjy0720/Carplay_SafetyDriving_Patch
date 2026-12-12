package com.evo6.carplayvoice.desktop;

import javax.swing.*;
import java.awt.*;
import java.awt.font.GlyphVector;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * PC 프로그램 켜질 때 부팅화면(안드로이드 SplashView 와 같은 모양): 어두운 남색 배경 위에 빨간 "Musthav"(Yellowtail 붓글씨)가
 * 왼쪽부터 써지고, 잠깐 멈췄다가 사라진 뒤 본 창을 띄운다. 클릭하면 바로 넘어감. 글꼴이 없으면 부팅화면 없이 바로 진행.
 */
final class DesktopSplash extends JWindow {
    private static final String WORD = "Musthav";
    private static final Color RED = new Color(0xE8, 0x1C, 0x2E);
    private static final int W = 640, H = 360;
    private static final long WRITE_MS = 1300, HOLD_MS = 600, FADE_MS = 350;

    private final Font font;
    private final Runnable then;
    private final long t0 = System.currentTimeMillis();
    private BufferedImage glowImg;
    private Timer timer;
    private boolean done;

    static void show(Runnable then) {
        Font f = null;
        try (java.io.InputStream in = DesktopSplash.class.getResourceAsStream("/fonts/Yellowtail-Regular.ttf")) {
            if (in != null) f = Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (Exception ignored) {}
        if (f == null) { then.run(); return; }
        try {
            new DesktopSplash(f, then).begin();
        } catch (Exception e) {   // 창을 못 띄우는 환경(투명 창 미지원 등)이면 부팅화면 없이 바로 본 창
            then.run();
        }
    }

    private DesktopSplash(Font base, Runnable then) {
        this.then = then;
        float size = 150f;
        Font f = base.deriveFont(size);
        FontMetrics fm = new Canvas().getFontMetrics(f);
        size = Math.min(size * (W * 0.78f) / fm.stringWidth(WORD), H * 0.32f);
        this.font = base.deriveFont(size);
        setSize(W, H);
        setLocationRelativeTo(null);
        try { setShape(new RoundRectangle2D.Double(0, 0, W, H, 28, 28)); } catch (Exception ignored) {}
        setAlwaysOnTop(true);
        JComponent c = new JComponent() {
            @Override protected void paintComponent(Graphics g) { paintSplash((Graphics2D) g); }
        };
        c.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { finish(); }
        });
        setContentPane(c);
    }

    private void begin() {
        setVisible(true);
        timer = new Timer(16, e -> {
            long t = System.currentTimeMillis() - t0;
            if (t >= WRITE_MS + HOLD_MS + FADE_MS) { finish(); return; }
            float fade = Math.max(0f, (t - WRITE_MS - HOLD_MS) / (float) FADE_MS);
            try { setOpacity(Math.max(0f, 1f - fade)); } catch (Exception ignored) {}
            repaint();
        });
        timer.start();
    }

    private void finish() {
        if (done) return;
        done = true;
        if (timer != null) timer.stop();
        dispose();
        then.run();
    }

    private static float ease(float x) { return (float) (0.5 - 0.5 * Math.cos(Math.PI * x)); }

    private void paintSplash(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        long t = System.currentTimeMillis() - t0;
        float write = ease(Math.min(1f, t / (float) WRITE_MS));
        float subA = Math.max(0f, Math.min(1f, (t - WRITE_MS * 0.7f) / 450f));
        g.setPaint(new GradientPaint(0, 0, new Color(0x1A2231), 0, H, new Color(0x080C14)));   // 앱과 같은 어두운 남색
        g.fillRect(0, 0, W, H);
        GlyphVector gv = font.createGlyphVector(g.getFontRenderContext(), WORD);
        Rectangle b = gv.getPixelBounds(g.getFontRenderContext(), 0, 0);
        float x = (W - b.width) / 2f - b.x, y = H * 0.47f - (b.y + b.height / 2f);
        Shape s = gv.getOutline(x, y);
        if (glowImg == null) glowImg = glow(s);
        // 써지는 효과: 붓글씨 기울기에 맞춘 비스듬한 경계가 왼쪽에서 오른쪽으로(위쪽이 오른쪽으로 기움)
        float slant = b.height * 0.35f, top = y + b.y - 10, bot = y + b.y + b.height + 10;
        float left = x + b.x - 20 - slant, right = x + b.x + b.width + 20, edge = left + (right - left) * write;
        Shape old = g.getClip();
        java.awt.geom.Path2D.Float clip = new java.awt.geom.Path2D.Float();
        clip.moveTo(0, 0); clip.lineTo(edge + slant, 0); clip.lineTo(edge + slant, top); clip.lineTo(edge, bot);
        clip.lineTo(edge, H); clip.lineTo(0, H); clip.closePath();
        g.clip(clip);
        g.drawImage(glowImg, 0, 0, null);
        float off = font.getSize2D() * 0.025f;
        g.setColor(new Color(5, 10, 30, 150));
        g.fill(gv.getOutline(x + off, y + off * 1.4f));
        g.setColor(RED);
        g.fill(s);
        g.setClip(old);
        if (write > 0f && write < 1f) {
            float r = font.getSize2D() * 0.07f, f = 0.75f - 0.35f * write, cy = y + b.y + b.height * f;
            edge += slant * (1f - f);   // 비스듬한 경계 위의 붓끝 자리
            int a = (int) (150 * Math.sin(Math.PI * write));
            for (int i = 3; i >= 1; i--) {
                g.setColor(new Color(255, 176, 184, Math.max(0, a / (i + 1))));
                float rr = r * i * 0.8f;
                g.fill(new java.awt.geom.Ellipse2D.Float(edge - rr, cy - rr, rr * 2, rr * 2));
            }
        }
        if (subA > 0f) {
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.max(12, (int) (font.getSize2D() * 0.12f))));
            String sub = "MINI 카플레이 안심주행 패치";
            g.setColor(new Color(180, 200, 230, (int) (200 * subA)));
            int sw = g.getFontMetrics().stringWidth(sub);
            g.drawString(sub, (W - sw) / 2f, y + b.y + b.height + g.getFont().getSize2D() * 2.2f + (1f - subA) * 12f);
        }
    }

    /** 글씨 둘레의 붉은 번짐(한 번만 만들어 둠): 작게 그려 키우는 방식의 흐림. */
    private static BufferedImage glow(Shape s) {
        int k = 4;
        BufferedImage small = new BufferedImage(W / k, H / k, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(1.0 / k, 1.0 / k);
        g.setColor(new Color(255, 40, 64, 120));
        g.setStroke(new BasicStroke(10f));
        g.fill(s);
        g.draw(s);
        g.dispose();
        BufferedImage big = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = big.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2.drawImage(small, 0, 0, W, H, null);
        g2.dispose();
        return big;
    }
}
