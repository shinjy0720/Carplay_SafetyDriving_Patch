package com.evo6.carplayvoice.desktop;

import com.evo6.carplayvoice.SshKeys;
import com.evo6.carplayvoice.core.AppUpdate;
import com.evo6.carplayvoice.core.DiagReset;
import com.evo6.carplayvoice.core.Engine;
import com.evo6.carplayvoice.core.HuShell;
import com.evo6.carplayvoice.core.Patch;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.prefs.Preferences;

/**
 * MINI 카플레이 안심주행 패치 — 데스크톱(Windows) 버전.
 * 핵심 로직(Patch/HuShell/Engine/DiagReset/SshKeys)은 안드로이드 앱과 공유한다.
 */
public class DesktopMain implements Engine.Ui {

    static final String VERSION = "1.0";
    static final String DEFAULT_HU_PW = "ts&SK412";

    // 다크 팔레트 (안드로이드 앱과 동일 톤)
    static final Color BG = new Color(0x0E1420), CARD = new Color(0x1A2231), FIELD = new Color(0x232C3D),
            LINE = new Color(0x2B3649), ACCENT = new Color(0x4A86F7), TEXT = new Color(0xE7ECF4),
            DIM = new Color(0x95A3BA), OKC = new Color(0x1E8E3E), BADC = new Color(0xD32F2F), WARNC = new Color(0xE8A33D);

    private final Preferences prefs = Preferences.userRoot().node("com/evo6/carplayvoice");
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat ts = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);
    private final File baseDir = new File(System.getProperty("user.home"), ".mini-carplay-patch");
    private final File backupDir = new File(baseDir, "backups");
    private Engine engine;
    private SshKeys keys;
    private volatile boolean busy;
    private volatile String lastError;   // 직전 작업 실패 사유(성공이면 null) — 대화형 흐름 제어용

    private JFrame frame;
    private JLabel status;
    private JTextArea logArea;
    private JProgressBar progBar;
    private JLabel progLabel, keyInfo, diagView, netInfo;
    private JCheckBox ackRisk, ackPark, usbBackup;
    private JTextField host, port, user, extra;
    private JPasswordField pass;
    private CardLayout cards;
    private JPanel pageHolder;
    // 초보용(대화형) / 전문가용(기존 화면) 전환
    private CardLayout modeLayout;
    private JPanel modeStack;
    private boolean chatMode = true;     // 기본은 초보용(대화형)
    private boolean testMode;            // 실제 차량 없이 연습
    private JButton tabBeg, tabExp, tabTest;
    private JPanel chatArea;             // 말풍선이 쌓이는 곳
    private JScrollPane chatScroll;
    private JComponent curChoices;       // 현재 선택지(클릭 시 제거)
    private JLabel[] stepChips;          // 진행 단계 칩
    private final java.util.List<JButton> actions = new java.util.ArrayList<>();
    private final java.util.List<JButton> tabs = new java.util.ArrayList<>();
    private int connMode = DesktopNet.MODE_WIRED;
    private final java.util.List<JButton> modeBtns = new java.util.ArrayList<>();

    public static void main(String[] args) {
        // 부팅화면(어두운 남색 배경 + 빨간 Musthav 붓글씨가 써짐) 뒤에 본 창
        SwingUtilities.invokeLater(() -> DesktopSplash.show(() -> new DesktopMain().build()));
    }

    private static String UI_FONT;

    /** 창(제목표시줄·작업표시줄) 아이콘을 앱 아이콘으로. */
    private static void applyIcon(JFrame f) {
        java.util.List<Image> imgs = new java.util.ArrayList<>();
        for (String r : new String[]{"/icons/app-256.png", "/icons/app-64.png", "/icons/app-32.png"}) {
            try (java.io.InputStream in = DesktopMain.class.getResourceAsStream(r)) {
                if (in != null) imgs.add(javax.imageio.ImageIO.read(in));
            } catch (Exception ignored) {}
        }
        if (!imgs.isEmpty()) f.setIconImages(imgs);
    }

    /** 설치 앱과 동일한 글꼴(마루부리)로 맞춘다. 번들 폰트가 없으면 기본 글꼴로 안전하게 동작. */
    private static void setupFonts() {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) {}
        try {
            GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
            String fam = null;
            for (String res : new String[]{"/fonts/MaruBuri-Regular.ttf", "/fonts/MaruBuri-Bold.ttf"}) {
                try (java.io.InputStream in = DesktopMain.class.getResourceAsStream(res)) {
                    if (in == null) continue;
                    Font f = Font.createFont(Font.TRUETYPE_FONT, in);
                    ge.registerFont(f);
                    if (fam == null) fam = f.getFamily();
                }
            }
            UI_FONT = fam;
        } catch (Exception e) { UI_FONT = null; }
        if (UI_FONT == null) return;
        for (Object key : java.util.Collections.list(UIManager.getDefaults().keys())) {
            Object val = UIManager.get(key);
            if (val instanceof javax.swing.plaf.FontUIResource) {
                javax.swing.plaf.FontUIResource fr = (javax.swing.plaf.FontUIResource) val;
                UIManager.put(key, new javax.swing.plaf.FontUIResource(UI_FONT, fr.getStyle(), fr.getSize()));
            }
        }
    }

    private void build() {
        setupFonts();
        backupDir.mkdirs();
        engine = new Engine(this, backupDir);
        keys = new SshKeys(new File(baseDir, "ssh"));

        frame = new JFrame("MINI 카플레이 안심주행 패치");
        applyIcon(frame);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(1000, 640));
        frame.getContentPane().setBackground(BG);
        frame.setLayout(new BorderLayout());

        frame.add(header(), BorderLayout.NORTH);

        // 전문가용: 기존 탭 + 페이지
        JPanel expertView = new JPanel(new BorderLayout());
        expertView.setBackground(BG);
        expertView.add(tabBar(), BorderLayout.NORTH);
        cards = new CardLayout();
        pageHolder = new JPanel(cards);
        pageHolder.setBackground(BG);
        pageHolder.add(wrapScroll(pageConnect()), "0");
        pageHolder.add(wrapScroll(pageDiagnose()), "1");
        pageHolder.add(wrapScroll(pagePatch()), "2");
        pageHolder.add(wrapScroll(pageFinish()), "3");
        pageHolder.add(wrapScroll(pageRestore()), "4");
        expertView.add(pageHolder, BorderLayout.CENTER);

        // 초보용: 대화형 채팅
        JPanel chatView = buildChatView();

        modeLayout = new CardLayout();
        modeStack = new JPanel(modeLayout);
        modeStack.setBackground(BG);
        modeStack.add(chatView, "chat");
        modeStack.add(expertView, "expert");

        // 설치 앱처럼: 가운데 내용 + 오른쪽 로그
        JPanel content = new JPanel(new BorderLayout(12, 0));
        content.setBackground(BG);
        content.setBorder(new EmptyBorder(0, 12, 10, 12));
        content.add(modeStack, BorderLayout.CENTER);
        content.add(bottom(), BorderLayout.EAST);
        frame.add(content, BorderLayout.CENTER);

        loadPrefs();
        showPage(0);
        setConnected(false);
        sizeToFit();
        frame.setVisible(true);
        log("MINI 카플레이 안심주행 패치 (PC) v" + appVersion() + " 시작");
        log("백업 폴더: " + backupDir.getAbsolutePath());
        checkAppUpdate(false);
        setChatMode(true);   // 기본은 초보용(대화형)
    }

    // ---------------------------------------------------------------- 공통 UI

    private JScrollPane wrapScroll(JComponent c) {
        JScrollPane sp = new JScrollPane(c);
        sp.setBorder(null);
        sp.getViewport().setBackground(BG);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        // 스크롤바가 아니라 창 크기로 내용이 다 보이도록, 스크롤팬이 '내용 전체 크기'를 선호 크기로 보고하게 한다.
        Dimension pref = c.getPreferredSize();
        sp.setPreferredSize(new Dimension(CONTENT_W, Math.min(pref.height + 44, 1600)));
        return sp;
    }

    static final int CONTENT_W = 720;

    /** 창을 '가장 긴 탭'이 스크롤 없이 들어가는 크기로 열되, 화면을 넘지 않게 제한한다. */
    private void sizeToFit() {
        frame.pack();
        Rectangle max = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int w = Math.min(1160, max.width - 40);
        int h = Math.min(760, max.height - 40);
        frame.setSize(Math.max(w, 1000), Math.max(h, 640));
        frame.setLocationRelativeTo(null);
    }

    private JPanel header() {
        JPanel h = new JPanel();
        h.setLayout(new BoxLayout(h, BoxLayout.Y_AXIS));
        h.setBackground(BG);
        h.setBorder(new EmptyBorder(10, 16, 6, 16));
        // 제목 줄: 왼쪽 제목, 오른쪽 '업데이트 확인' 버튼
        JPanel titleRow = new JPanel();
        titleRow.setLayout(new BoxLayout(titleRow, BoxLayout.X_AXIS));
        titleRow.setBackground(BG);
        titleRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleRow.add(label("MINI 카플레이 안심주행 패치", TEXT, 17, true));
        titleRow.add(Box.createHorizontalGlue());
        tabBeg = modeTab("초보용", true);
        tabExp = modeTab("전문가용", false);
        titleRow.add(tabBeg);
        titleRow.add(Box.createHorizontalStrut(6));
        titleRow.add(tabExp);
        titleRow.add(Box.createHorizontalStrut(12));
        JButton hdrUpd = pill("업데이트 확인", FIELD, 12f);
        hdrUpd.setBorder(new EmptyBorder(7, 14, 7, 14));
        hdrUpd.addActionListener(e -> { log("앱 업데이트 확인 중…"); checkAppUpdate(true); });
        titleRow.add(hdrUpd);
        titleRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        h.add(titleRow);
        h.add(label("NBT EVO ID6  ·  Made by 'I Love Mini' Musthav", DIM, 11, false));
        status = new JLabel("연결 안 됨", SwingConstants.CENTER) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        status.setForeground(Color.WHITE);
        status.setFont(uiFont(Font.BOLD, 15));
        status.setOpaque(false);
        status.setBackground(BADC);
        status.setBorder(new EmptyBorder(9, 12, 9, 12));
        status.setAlignmentX(Component.LEFT_ALIGNMENT);
        status.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        h.add(Box.createVerticalStrut(6));
        h.add(status);
        h.add(updatePanel());   // 새 앱 버전이 있을 때만 보임
        return h;
    }

    private JPanel tabBar() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        row.setBackground(BG);
        String[] names = {"1 연결", "2 진단", "3 패치", "4 마무리", "↺ 복원·도구"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            JButton t = pill(names[i], CARD, 13f);
            t.setBorder(new EmptyBorder(9, 16, 9, 16));
            t.addActionListener(e -> showPage(idx));
            tabs.add(t);
            row.add(t);
        }
        return row;
    }

    /** 우측 세로 로그 패널(설치 앱처럼 화면 오른쪽). */
    private JPanel bottom() {
        JPanel b = new JPanel(new BorderLayout(0, 6));
        b.setBackground(BG);
        b.setPreferredSize(new Dimension(340, 100));
        b.setMinimumSize(new Dimension(300, 100));
        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(BG);
        top.add(label("실시간 로그", TEXT, 14, true), BorderLayout.WEST);
        JButton copy = pill("로그 복사", FIELD, 12f);
        copy.setBorder(new EmptyBorder(6, 12, 6, 12));
        copy.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(logArea.getText()), null);
            toast("로그를 복사했습니다.");
        });
        top.add(copy, BorderLayout.EAST);
        b.add(top, BorderLayout.NORTH);
        logArea = new JTextArea(10, 20);
        logArea.setEditable(false);
        logArea.setLineWrap(true);
        logArea.setOpaque(false);
        logArea.setForeground(TEXT);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        logArea.setMargin(new Insets(8, 8, 8, 8));
        JScrollPane sp = new JScrollPane(logArea);
        b.add(roundScrollBox(sp, new Color(0x0A0F18)), BorderLayout.CENTER);   // 모서리까지 둥근 로그 블록
        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.setBackground(BG);
        progLabel = label("대기", DIM, 12, false);
        south.add(progLabel, BorderLayout.NORTH);
        progBar = new JProgressBar(0, 1000);
        progBar.setForeground(ACCENT);
        progBar.setBackground(FIELD);
        south.add(progBar, BorderLayout.SOUTH);
        b.add(south, BorderLayout.SOUTH);
        return b;
    }

    private JLabel label(String s, Color c, int size, boolean bold) {
        JLabel l = new JLabel("<html>" + s.replace("\n", "<br>") + "</html>");
        l.setForeground(c);
        l.setFont(new Font(UI_FONT != null ? UI_FONT : "Dialog", bold ? Font.BOLD : Font.PLAIN, size));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private JPanel card(JPanel box, String title) {
        JPanel c = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(CARD); g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
                g2.setColor(LINE); g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 18, 18);
                g2.dispose();
            }
        };
        c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS));
        c.setOpaque(false);
        c.setBorder(new EmptyBorder(12, 16, 12, 16));
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        if (title != null) { c.add(label(title, TEXT, 16, true)); c.add(Box.createVerticalStrut(4)); }
        box.add(c);
        box.add(Box.createVerticalStrut(8));
        return c;
    }

    private JPanel pageBox() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(BG);
        p.setBorder(new EmptyBorder(6, 10, 8, 10));
        return p;
    }

    private void desc(JPanel c, String s, Color col) {
        JLabel l = label(s, col, 13, false);
        l.setMaximumSize(new Dimension(680, 100));
        c.add(l);
        c.add(Box.createVerticalStrut(4));
    }

    private static void roundFieldPaint(JComponent c, Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(c.getBackground()); g2.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 12, 12);
        g2.setColor(LINE); g2.drawRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 12, 12);
        g2.dispose();
    }

    private JTextField mkField(boolean password) {
        JTextField f = password
                ? new JPasswordField() { @Override protected void paintComponent(Graphics g) { roundFieldPaint(this, g); super.paintComponent(g); } }
                : new JTextField()     { @Override protected void paintComponent(Graphics g) { roundFieldPaint(this, g); super.paintComponent(g); } };
        f.setOpaque(false);
        f.setBackground(FIELD); f.setForeground(TEXT); f.setCaretColor(TEXT);
        f.setFont(uiFont(Font.PLAIN, 13));
        f.setBorder(new EmptyBorder(8, 12, 8, 12));
        f.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        f.setAlignmentX(Component.LEFT_ALIGNMENT);
        return f;
    }

    private JTextField fieldRow(JPanel c, String hint, boolean password) {
        c.add(label(hint, DIM, 12, false));
        JTextField f = mkField(password);
        c.add(f);
        c.add(Box.createVerticalStrut(6));
        return f;
    }

    /** 라벨 달린 입력칸 두 개를 한 줄에. (IP·포트처럼 짧은 값) */
    private JTextField[] fieldRow2(JPanel c, String hintA, String hintB) {
        JPanel row = new JPanel(new GridLayout(1, 2, 8, 0));
        row.setBackground(CARD);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
        JTextField a = cellField(row, hintA), b = cellField(row, hintB);
        c.add(row);
        c.add(Box.createVerticalStrut(6));
        return new JTextField[]{a, b};
    }

    private JTextField cellField(JPanel row, String hint) {
        JPanel col = new JPanel();
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        col.setBackground(CARD);
        col.add(label(hint, DIM, 12, false));
        JTextField f = mkField(false);
        col.add(f);
        row.add(col);
        return f;
    }

    private void styleBtn(JButton b, boolean primary, boolean danger) {
        b.setFocusPainted(false);
        b.setForeground(primary || danger ? Color.WHITE : TEXT);
        b.setBackground(danger ? BADC : primary ? ACCENT : FIELD);
        b.setBorder(new EmptyBorder(10, 14, 10, 14));
    }

    private JButton btn(JPanel c, String label, boolean primary, boolean danger, Runnable onClick) {
        JButton b = pill(label, danger ? BADC : primary ? ACCENT : FIELD, 14f);
        b.setBorder(new EmptyBorder(11, 14, 11, 14));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        b.addActionListener(e -> clicked(b, onClick));
        c.add(b);
        c.add(Box.createVerticalStrut(8));
        actions.add(b);
        return b;
    }

    /** 작업을 시작시킨 버튼과 원래 글자(작업이 끝나면 되돌림). */
    private JButton pressedBtn;
    private String pressedText;

    /** 버튼 동작 + 작업이 시작됐으면 끝날 때까지 버튼 글자에 "⏳ … 중". */
    private void clicked(JButton b, Runnable onClick) {
        boolean wasBusy = busy;
        onClick.run();
        if (!wasBusy && busy && pressedBtn == null) {
            pressedBtn = b;
            pressedText = b.getText();
            b.setText("⏳ " + pressedText + " 중…");
        }
    }

    private JPanel btnRow(JPanel c) {
        JPanel r = new JPanel(new GridLayout(1, 0, 8, 0));
        r.setBackground(CARD);
        r.setAlignmentX(Component.LEFT_ALIGNMENT);
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        c.add(r);
        c.add(Box.createVerticalStrut(8));
        return r;
    }

    private JButton rowBtn(JPanel row, String label, Runnable onClick) {
        JButton b = pill(label, FIELD, 13.5f);
        b.setBorder(new EmptyBorder(10, 12, 10, 12));
        b.addActionListener(e -> clicked(b, onClick));
        row.add(b);
        actions.add(b);
        return b;
    }

    private JCheckBox check(JPanel c, String label) {
        JCheckBox cb = new JCheckBox(label);
        cb.setBackground(CARD); cb.setForeground(TEXT);
        cb.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.add(cb);
        return cb;
    }

    private void modeSelector(JPanel c) {
        c.add(label("연결 방식", DIM, 12, false));
        c.add(Box.createVerticalStrut(4));
        JPanel row = new JPanel(new GridLayout(1, 0, 8, 0));
        row.setBackground(CARD);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        String[] labels = {"유선 · ENET 케이블", "무선 · WiFi OBD"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            JButton b = pill(labels[i], FIELD, 13f);
            b.setBorder(new EmptyBorder(10, 10, 10, 10));
            b.addActionListener(e -> { connMode = idx; styleModes(); savePrefs(); });
            row.add(b); modeBtns.add(b);
        }
        c.add(row);
        c.add(Box.createVerticalStrut(10));
        styleModes();
    }

    private void styleModes() {
        for (int i = 0; i < modeBtns.size(); i++)
            pillColor(modeBtns.get(i), i == connMode ? ACCENT : FIELD);
    }

    // ---------------------------------------------------------------- 페이지

    private JPanel pageConnect() {
        JPanel box = pageBox();
        JPanel c1 = card(box, "시작 전 확인");
        desc(c1, "SSH는 다른 도구로 미리 열어둔 상태여야 합니다.", WARNC);
        ackRisk = check(c1, "이 작업은 헤드유닛 고장의 위험이 있고, 작업의 책임은 본인에게 있습니다.");
        ackPark = check(c1, "차량은 정차 상태에서 시동이 걸려 있어야 합니다.");

        JPanel c3 = card(box, "접속 정보");
        modeSelector(c3);
        JTextField[] hp = fieldRow2(c3, "헤드유닛 IP (비우면 자동 검색)", "포트 (기본 22)");
        host = hp[0]; port = hp[1];
        user = fieldRow(c3, "계정 (예: root)", false);
        pass = (JPasswordField) fieldRow(c3, "비밀번호", true);
        extra = fieldRow(c3, "추가 검색 대역 (선택, 예: 192.168.16.)", false);
        c3.add(Box.createVerticalStrut(8));
        JPanel row = btnRow(c3);
        rowBtn(row, "연결", () -> connect(false));
        rowBtn(row, "자동 검색", () -> connect(true));
        rowBtn(row, "연결 끊기", () -> runJob("연결 끊기", () -> { engine.detach(); log("연결을 끊었습니다."); }));
        netInfo = label("", DIM, 12, false);
        c3.add(netInfo);

        JPanel c4 = card(box, "SSH 키 (선택)");
        desc(c4, "비밀번호 대신 키 로그인을 쓸 때만. 공개키를 헤드유닛에 등록하거나 개인키를 가져오세요.", DIM);
        JPanel krow = btnRow(c4);
        rowBtn(krow, "앱 공개키 복사", () -> runJob("공개키", () -> {
            String pk = keys.appPublicKey();
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(pk), null);
            log("앱 공개키(헤드유닛 authorized_keys에 등록):\n" + pk);
            SwingUtilities.invokeLater(() -> { toast("공개키를 복사했습니다."); updateKeyInfo(); });
        }));
        rowBtn(krow, "개인키 가져오기…", this::importKey);
        rowBtn(krow, "가져온 키 삭제", () -> { keys.deleteUser(); updateKeyInfo(); toast("가져온 키를 삭제했습니다."); });
        keyInfo = label("", DIM, 12, false);
        c4.add(keyInfo);
        updateKeyInfo();
        desc(c4, "패치 방법 원문: PirouetteFlip · CC BY-NC-SA 4.0 (비상업·출처표기·동일조건)", DIM);
        return box;
    }

    private JPanel pageDiagnose() {
        JPanel box = pageBox();
        JPanel c = card(box, "지원 여부 진단");
        desc(c, "패치 파일을 PC로 받아 차량과의 위치를 확인합니다.", DIM);
        desc(c, "패치 대상을 못찾았을 경우 백업파일을 저장해서 카페에 올려주세요.", DIM);
        btn(c, "진단 시작", true, false, () -> runJob("진단", () -> {
            Patch.Analysis a = engine.diagnose();
            SwingUtilities.invokeLater(() -> diagView.setText("<html>" + a.describe().replace("\n", "<br>") + "</html>"));
        }));
        btn(c, "백업 내보내기…", false, false, this::exportBackup);
        diagView = label("아직 진단하지 않았습니다", TEXT, 14, true);
        c.add(diagView);
        return box;
    }

    private JPanel pagePatch() {
        JPanel box = pageBox();
        JPanel c = card(box, "안심주행 패치 적용");
        desc(c, "패치파일을 적용합니다. 검증 실패 시 중단되며, 적용 시작 후에는 연결이 끊겨도 완료됩니다.", DIM);
        usbBackup = check(c, "USB에도 원본을 백업합니다 (/fs/usb0)");
        c.add(Box.createVerticalStrut(8));
        btn(c, "패치 적용", true, false, () -> {
            if (!acked()) return;
            if (!confirm("헤드유닛의 Connectivity를 패치합니다.\n작업 중 앱을 닫거나 연결을 끊지 마세요. 진행할까요?")) return;
            runJob("패치", () -> {
                engine.patch(usbBackup.isSelected());
                SwingUtilities.invokeLater(() -> info("패치 완료", "패치가 끝났고 교체 파일까지 검증했습니다. '마무리'에서 재부팅해 주세요."));
            });
        });
        return box;
    }

    private JPanel pageFinish() {
        JPanel box = pageBox();
        JPanel c1 = card(box, "적용 확인");
        desc(c1, "헤드유닛 재부팅 전 적용상태를 확인합니다", DIM);
        btn(c1, "패치 상태 확인", true, false, () -> runJob("상태 확인", () -> engine.status()));
        desc(c1, "재부팅 후 안내음 로그를 확인하고자 하면 눌러주세요", DIM);
        btn(c1, "안내음 로그 보기", false, false, () -> runJob("로그 확인", () -> log(engine.guidanceLog())));

        JPanel c2 = card(box, "재부팅");
        btn(c2, "헤드유닛 재부팅", true, false, this::rebootHeadUnit);
        return box;
    }

    private JPanel pageRestore() {
        JPanel box = pageBox();
        JPanel c = card(box, "원본 복원");
        desc(c, "복원 전 현재 파일과 같은 펌웨어인지 비교하며, 복원 후에는 재부팅해 주세요.", DIM);
        btn(c, "차량 내부 백업(Connectivity.orig)으로 복원", false, true, () -> { if (acked()) runJob("복원", () -> engine.restoreFromOrig()); });
        btn(c, "앱 백업에서 복원…", false, false, () -> { if (acked()) pickAppBackup(); });
        btn(c, "파일 선택해 복원…", false, false, () -> { if (acked()) restoreFromFile(); });
        JPanel u = card(box, "앱 업데이트");
        desc(u, "새 버전이 있으면 프로그램을 열 때 위에 알림이 뜹니다. 여기서 직접 확인할 수도 있습니다(로그인 불필요).", DIM);
        btn(u, "앱 업데이트 확인 (지금 v" + appVersion() + ")", false, false, this::onAppUpdate);
        return box;
    }

    private void showPage(int idx) {
        cards.show(pageHolder, String.valueOf(idx));
        for (int i = 0; i < tabs.size(); i++)
            pillColor(tabs.get(i), i == idx ? ACCENT : CARD);
    }

    // ---------------------------------------------------------------- 연결

    private int port() {
        try { return Integer.parseInt(port.getText().trim()); } catch (Exception e) { return 22; }
    }

    private void connect(boolean forceScan) {
        if (!acked()) return;
        savePrefs();
        final String h = host.getText().trim();
        final int pt = port();
        final String u = user.getText().trim();
        final String pw = new String(pass.getPassword());
        final String ex = extra.getText();
        if (u.isEmpty()) { toast("계정을 넣어 주세요."); return; }
        runJob("연결", () -> {
            final int mode = connMode;
            final String modeName = mode == DesktopNet.MODE_WIRELESS ? "무선" : "유선";
            engine.detach();
            SwingUtilities.invokeLater(() -> setConnected(false));
            List<String> mine = DesktopNet.localIPv4();
            List<String> modeIps = DesktopNet.localIPv4(mode);
            SwingUtilities.invokeLater(() -> netInfo.setText(modeName + " · PC 주소 " + modeIps));
            com.jcraft.jsch.SocketFactory sf = DesktopNet.jsch(mode == DesktopNet.MODE_WIRELESS ? 10000 : 8000);
            java.util.List<String> candidates = new java.util.ArrayList<>();
            if (!h.isEmpty()) candidates.add(h);
            if (forceScan || h.isEmpty()) {
                List<String> pre = DesktopNet.prefixes(mode, modeIps, ex);
                int st = mode == DesktopNet.MODE_WIRELESS ? 800 : 400;
                step("HU 검색 중 · " + modeName);
                log("검색 대역: " + String.join("0/24, ", pre) + "0/24 · 포트 " + pt);
                LinkedHashMap<String, DesktopNet.Host> found = DesktopNet.scan(pre, mine, pt, st, (d, t) -> progress("HU 검색 중", d, t));
                if (found.isEmpty()) log("SSH 응답 호스트를 찾지 못했습니다.");
                else for (java.util.Map.Entry<String, DesktopNet.Host> e : found.entrySet())
                    log("  " + e.getKey() + "  " + (e.getValue().banner.isEmpty() ? "(식별 없음)" : e.getValue().banner)
                            + (e.getValue().bmwDiag ? " · 진단포트(차량)" : "")
                            + (DesktopNet.looksLikeOtherDevice(e.getValue().banner) ? " · PC/NAS로 보임" : ""));
                java.util.List<String> hosts = new java.util.ArrayList<>(found.keySet());
                hosts.removeAll(candidates);
                java.util.List<String> car = new java.util.ArrayList<>();
                for (String x : hosts) if (found.get(x).bmwDiag && !DesktopNet.looksLikeOtherDevice(found.get(x).banner)) car.add(x);
                hosts.removeAll(car); hosts.addAll(0, car);
                candidates.addAll(hosts);
            }
            if (candidates.isEmpty()) throw new Engine.Abort("SSH 응답 호스트를 찾지 못했습니다. 케이블/네트워크·SSH 개방 상태를 확인해 주세요.");
            boolean sawSsh = false;
            for (String cand : candidates) {
                step("SSH 연결 중 · " + cand);
                HuShell s;
                try { s = HuShell.connect(cand, pt, u, pw, keys.load(), sf, mode == DesktopNet.MODE_WIRELESS ? 20000 : 15000); }
                catch (Exception e) { log(cand + " — 로그인 실패: " + e.getMessage()); sawSsh = true; continue; }
                sawSsh = true;
                if (s.locate(Patch.LIVE, msg -> log(msg))) {
                    log(cand + " — Connectivity 확인" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + ". 이 노드로 연결합니다.");
                    engine.attach(s);
                    final String fc = cand;
                    SwingUtilities.invokeLater(() -> { setConnected(true); host.setText(fc); savePrefs(); showPage(1); });
                    log("연결 완료 — '진단'을 누르세요.");
                    return;
                }
                log(cand + " — Connectivity 없음(이 노드·hu-jacinto·hu-omap 모두).");
                if (s.locate("/fs/sda0/opt/conn/bin/Connectivity", null)) {
                    log(cand + " — /opt/conn/bin 에는 안 보이지만 디스크 원본(/fs/sda0/opt/conn/bin/Connectivity)이 있습니다" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + ".");
                    log("  CarPlay HUD 고급설정(플러그인)이 바꿔 둔 링크가 깨진 상태로 보입니다. 원본은 지워지지 않았습니다. 디스크 원본으로 연결합니다.");
                    engine.attach(s);
                    final String fc3 = cand;
                    SwingUtilities.invokeLater(() -> { setConnected(true); host.setText(fc3); savePrefs(); showPage(1); });
                    log("연결 완료 — '진단'을 누르세요.");
                    return;
                }
                if (s.locateDir("/opt/conn/bin")) {
                    log(cand + " — /opt/conn/bin 폴더는 있음" + (s.node().isEmpty() ? "" : " (" + s.node() + ")") + " → 복원 전용으로 연결합니다.");
                    log("⚠ Connectivity 실행파일이 없습니다(폴더만 있음). 카플레이·블루투스가 안 될 수 있습니다. 패치는 할 수 없고, '↺ 복원·도구'에서 원본 파일로 복원만 가능합니다. 반드시 이 차에서 받은 백업 파일을 쓰세요.");
                    engine.attach(s);
                    final String fc2 = cand;
                    SwingUtilities.invokeLater(() -> { setConnected(true); host.setText(fc2); savePrefs(); showPage(4); });
                    return;
                }
                s.close();
            }
            throw new Engine.Abort(sawSsh ? "SSH 노드는 찾았지만 Connectivity 노드를 찾지 못했습니다. 계정·비밀번호를 확인해 주세요."
                    : "SSH 접속 실패. 로그를 확인해 주세요.");
        });
    }

    private boolean wasConnected;  // 접속돼 있다가 끊기면 IP 칸을 비운다(다른 차량에 이전 IP 가 남지 않게)

    private void setConnected(boolean c) {
        if (!c && wasConnected && host != null) host.setText("");
        wasConnected = c;
        status.setText(c ? "연결됨" : "연결 안 됨");
        status.setBackground(c ? OKC : BADC);
    }

    // ---------------------------------------------------------------- ECU 재부팅

    /** 하나의 재부팅 버튼: SSH 재부팅(유선·WiFi OBD 모두) → 안 되면 ECU 리셋(6801) 폴백. */
    private void rebootHeadUnit() {
        if (!acked()) return;
        if (!confirm("헤드유닛을 재시작합니다.\n주차·시동(ACC) ON, 다른 진단/코딩 도구 미연결 상태에서 진행하세요. 계속할까요?")) return;
        runJob("재부팅", () -> {
            boolean done = engine.rebootViaSsh(engine.patchStarted);  // 1) SSH 재부팅 (패치했으면 검증, 아니면 바로)
            if (!done) {
                log("SSH 재부팅이 안 돼 ECU 리셋(6801)을 시도합니다.");
                String ip = host.getText().trim();
                if (!ip.isEmpty()) {
                    step("ECU 리셋 전송 · " + ip + ":" + DiagReset.PORT);
                    try {
                        DiagReset.Verdict v = DesktopNet.ecuReset(ip, 0x01, 6000);
                        done = v == DiagReset.Verdict.POSITIVE || v == DiagReset.Verdict.ACKED;
                        log("ECU 리셋 응답: " + v);
                    } catch (java.io.IOException e) {
                        log("전송 후 연결이 끊겼습니다(" + e.getMessage() + "). 재시작 중일 수 있습니다.");
                        done = true;
                    }
                }
            }
            final boolean ok = done;
            SwingUtilities.invokeLater(() -> {
                setConnected(false);
                info("재부팅", ok ? "재부팅 명령을 보냈습니다. 재시작될 때까지 기다리세요."
                                  : "재부팅에 실패했습니다. 유선 ENET으로 연결하거나 잠시 후 다시 시도해 주세요.");
            });
        });
    }

    // ---------------------------------------------------------------- 백업/복원/키

    private void exportBackup() {
        File f = engine.lastBackup();
        if (f == null) { List<File> all = engine.listBackups(); if (!all.isEmpty()) f = all.get(all.size() - 1); }
        if (f == null) f = engine.lastRaw();  // 미지원 펌웨어: 진단 때 받아온 파일
        if (f == null) { toast("내보낼 파일이 없습니다. 먼저 진단을 실행해 주세요."); return; }
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File(f.getName()));
        if (fc.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        final File src = f, dst = fc.getSelectedFile();
        runJob("내보내기", () -> {
            byte[] d = Engine.readFile(src);
            try (java.io.OutputStream os = new java.io.FileOutputStream(dst)) { os.write(d); }
            if (!Patch.sha256(Engine.readFile(dst)).equals(Patch.sha256(d))) throw new Engine.Abort("저장 파일이 원본과 다릅니다");
            log("저장 완료(검증됨): " + dst.getAbsolutePath());
        });
    }

    private void importKey() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        final File f = fc.getSelectedFile();
        runJob("키 가져오기", () -> {
            keys.importUser(Engine.readFile(f));
            log("개인키를 가져왔습니다. 다음 연결부터 키 로그인을 먼저 시도합니다.");
            SwingUtilities.invokeLater(this::updateKeyInfo);
        });
    }

    private void restoreFromFile() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        final File f = fc.getSelectedFile();
        runJob("파일로 복원", () -> engine.restoreFromBytes(Engine.readFile(f), f.getName()));
    }

    private void pickAppBackup() {
        List<File> all = engine.listBackups();
        if (all.isEmpty()) { toast("앱 폴더에 백업이 없습니다."); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).getName();
        String sel = (String) JOptionPane.showInputDialog(frame, "복원할 백업 선택 (원본만 가능)", "앱 백업 복원",
                JOptionPane.PLAIN_MESSAGE, null, names, names[0]);
        if (sel == null) return;
        File chosen = null; for (File x : all) if (x.getName().equals(sel)) chosen = x;
        final File f = chosen;
        runJob("복원", () -> engine.restoreFromBytes(Engine.readFile(f), f.getName()));
    }

    private void updateKeyInfo() {
        int n = keys.load().size();
        keyInfo.setText(n == 0 ? "등록된 키 없음 (비밀번호로만 로그인)" : "로그인에 쓸 키 " + n + "개" + (keys.hasUser() ? " (가져온 키 포함)" : " (앱 키)"));
    }

    // ---------------------------------------------------------------- 작업 실행 / Engine.Ui

    // ==================== 초보용(대화형) ====================

    private static final String[] STEP_NAMES = {"준비", "연결", "패치", "마무리"};

    private static boolean isDark(Color c) { return (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) < 140; }
    private static Color brighten(Color c) { return new Color(Math.min(255, c.getRed() + 24), Math.min(255, c.getGreen() + 24), Math.min(255, c.getBlue() + 24)); }

    /** 룩앤필이 색을 무시해도 보이도록 배경·글자를 직접 그리는 둥근 버튼. fillRef[0] 로 색을 동적으로 바꿀 수 있다. */
    private JButton pill(String text, Color fill, float fontSize) {
        final Color[] ref = { fill };
        JButton b = new JButton(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Color f = ref[0];
                if (!isEnabled()) f = new Color((f.getRed()+BG.getRed())/2,(f.getGreen()+BG.getGreen())/2,(f.getBlue()+BG.getBlue())/2);
                else if (getModel().isPressed()) f = f.darker();
                else if (getModel().isRollover()) f = brighten(f);
                int w = getWidth(), h = getHeight();
                g2.setColor(f);
                g2.fillRoundRect(0, 0, w, h, 16, 16);
                g2.setColor(isDark(f) ? Color.WHITE : new Color(0x08121F));
                g2.setFont(getFont());
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(getText(), (w - fm.stringWidth(getText())) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
                g2.dispose();
            }
        };
        b.putClientProperty("fillRef", ref);
        b.setContentAreaFilled(false); b.setBorderPainted(false); b.setFocusPainted(false); b.setOpaque(false);
        b.setFont((UI_FONT != null ? new Font(UI_FONT, Font.BOLD, 12) : b.getFont()).deriveFont(Font.BOLD, fontSize));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    @SuppressWarnings("unchecked")
    private void pillColor(JButton b, Color fill) {
        Object r = b.getClientProperty("fillRef");
        if (r instanceof Color[]) { ((Color[]) r)[0] = fill; b.repaint(); }
    }

    private JButton modeTab(String label, boolean chat) {
        JButton b = pill(label, FIELD, 12f);
        b.setBorder(new EmptyBorder(7, 16, 7, 16));
        b.addActionListener(e -> setChatMode(chat));
        return b;
    }

    private void styleModeTabs() {
        if (tabBeg != null) pillColor(tabBeg, chatMode ? ACCENT : FIELD);
        if (tabExp != null) pillColor(tabExp, chatMode ? FIELD : ACCENT);
    }

    private void setChatMode(boolean chat) {
        chatMode = chat;
        styleModeTabs();
        if (modeLayout != null) modeLayout.show(modeStack, chat ? "chat" : "expert");
        if (chat && chatArea != null && chatArea.getComponentCount() == 0) convStart();
    }

    /** 초보용 채팅 화면: 위 단계 칩 + 아래 말풍선(아래에서부터 쌓임). */
    private JPanel buildChatView() {
        JPanel v = new JPanel(new BorderLayout());
        v.setBackground(BG);
        v.setBorder(new EmptyBorder(8, 16, 8, 16));
        // 단계 칩 + 테스트 토글
        JPanel chips = new JPanel();
        chips.setLayout(new BoxLayout(chips, BoxLayout.X_AXIS));
        chips.setBackground(BG);
        chips.setBorder(new EmptyBorder(0, 0, 8, 0));
        stepChips = new JLabel[STEP_NAMES.length];
        for (int i = 0; i < STEP_NAMES.length; i++) {
            RoundChip chip = new RoundChip((i + 1) + " " + STEP_NAMES[i]);
            chip.setForeground(DIM);
            chip.setFont(uiFont(Font.BOLD, 13));
            chip.setBorder(new EmptyBorder(6, 14, 6, 14));
            stepChips[i] = chip;
            chips.add(chip);
            chips.add(Box.createHorizontalStrut(6));
        }
        chips.add(Box.createHorizontalGlue());
        tabTest = pill("🧪 테스트", FIELD, 12f);
        tabTest.setBorder(new EmptyBorder(6, 14, 6, 14));
        tabTest.addActionListener(e -> toggleTest());
        styleTestTab();
        chips.add(tabTest);
        v.add(chips, BorderLayout.NORTH);
        // 채팅 영역(아래 정렬 + 넘치면 스크롤)
        chatArea = new JPanel();
        chatArea.setLayout(new BoxLayout(chatArea, BoxLayout.Y_AXIS));
        chatArea.setOpaque(false);
        chatArea.setBorder(new EmptyBorder(10, 12, 10, 12));
        JPanel bottomHold = new JPanel(new BorderLayout());
        bottomHold.setOpaque(false);
        bottomHold.add(chatArea, BorderLayout.SOUTH);   // 아래에서부터 쌓임
        ChatView host2 = new ChatView(bottomHold);
        chatScroll = new JScrollPane(host2, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        chatScroll.getVerticalScrollBar().setUnitIncrement(24);
        v.add(roundScrollBox(chatScroll, CARD), BorderLayout.CENTER);   // 모서리까지 둥근 채팅 블록
        return v;
    }

    private void styleTestTab() {
        if (tabTest == null) return;
        tabTest.setText(testMode ? "테스트 종료" : "🧪 테스트");
        pillColor(tabTest, testMode ? WARNC : FIELD);
    }

    private void toggleTest() {
        testMode = !testMode;
        styleTestTab();
        log(testMode ? "· 테스트 모드 켜짐 — 실제 차량 연결 없이 연습만 합니다(아무것도 바뀌지 않음)."
                     : "· 테스트 모드 꺼짐 — 이제부터 실제로 동작합니다.");
        if (chatMode && chatArea != null && chatArea.getComponentCount() > 0)
            aiSay(testMode ? "테스트 모드를 켰어요. 실제 차량에 연결하지 않고 끝까지 연습할 수 있어요. 아무것도 실제로 바뀌지 않아요."
                           : "테스트 모드를 껐어요. 이제부터는 실제로 동작하니 차량 연결을 확인하세요.");
    }

    private void updateChips(int active) {
        if (stepChips == null) return;
        for (int i = 0; i < stepChips.length; i++) {
            boolean on = i == active, done = i < active;
            RoundChip c = (RoundChip) stepChips[i];
            c.fill = on ? ACCENT : null;
            c.setForeground(on ? Color.WHITE : done ? OKC : DIM);
            c.repaint();
        }
    }

    // ---- 말풍선 엔진 ----

    private void aiSay(String text) { addBubble(text, true); }

    private Font uiFont(int style, float size) {
        return (UI_FONT != null ? new Font(UI_FONT, style, Math.round(size)) : new Font("Dialog", style, Math.round(size)));
    }

    private void addBubble(String text, boolean ai) {
        if (chatArea == null) return;
        JPanel line = new JPanel();
        line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
        line.setOpaque(false);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setBorder(new EmptyBorder(4, 0, 4, 0));
        final Color fill = ai ? new Color(0x27405F) : ACCENT;
        JPanel bubble = new RoundFill(fill, 14);
        bubble.setLayout(new BorderLayout());
        bubble.setBorder(new EmptyBorder(9, 13, 9, 13));
        bubble.setMaximumSize(new Dimension(560, Integer.MAX_VALUE));
        JTextArea ta = new JTextArea(text);
        ta.setLineWrap(true); ta.setWrapStyleWord(true); ta.setEditable(false); ta.setOpaque(false);
        ta.setForeground(ai ? TEXT : Color.WHITE);
        ta.setFont(uiFont(Font.PLAIN, 14));
        ta.setColumns(34);
        bubble.add(ta, BorderLayout.CENTER);
        bubble.setAlignmentY(Component.TOP_ALIGNMENT);
        if (ai) {
            JComponent av = new JComponent() {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    int d = Math.min(getWidth(), getHeight()) - 1;
                    g2.setColor(ACCENT); g2.fillOval((getWidth() - d) / 2, (getHeight() - d) / 2, d, d);
                    g2.setColor(Color.WHITE); g2.setFont(getFont());
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString("AI", (getWidth() - fm.stringWidth("AI")) / 2, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                    g2.dispose();
                }
            };
            av.setFont(uiFont(Font.BOLD, 11));
            av.setPreferredSize(new Dimension(30, 30));
            av.setMaximumSize(new Dimension(30, 30));
            av.setAlignmentY(Component.TOP_ALIGNMENT);
            line.add(av);
            line.add(Box.createHorizontalStrut(8));
            line.add(bubble);
            line.add(Box.createHorizontalGlue());
        } else {
            line.add(Box.createHorizontalGlue());
            line.add(bubble);
        }
        chatArea.add(line);
        chatArea.revalidate(); chatArea.repaint();
        chatScrollToBottom();
    }

    private static final class Choice { final String label; final Runnable act; Choice(String l, Runnable a){label=l;act=a;} }
    private Choice ch(String label, Runnable act) { return new Choice(label, act); }

    private void choices(Choice... cs) {
        if (chatArea == null) return;
        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setOpaque(false);
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        curChoices = box;
        final JPanel self = box;
        for (Choice c : cs) {
            JPanel line = new JPanel();
            line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
            line.setOpaque(false);
            line.setAlignmentX(Component.LEFT_ALIGNMENT);
            line.setBorder(new EmptyBorder(3, 0, 3, 0));
            line.add(Box.createHorizontalGlue());
            JButton b = pill(c.label, ACCENT, 13.5f);
            b.setBorder(new EmptyBorder(11, 18, 11, 18));
            b.addActionListener(e -> {
                if (curChoices == self) { chatArea.remove(self); curChoices = null; }
                addBubble(c.label, false);
                c.act.run();
            });
            line.add(b);
            box.add(line);
        }
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        chatArea.add(box);
        chatArea.revalidate(); chatArea.repaint();
        chatScrollToBottom();
    }

    private void chatScrollToBottom() {
        if (chatScroll == null) return;
        SwingUtilities.invokeLater(() -> {
            chatScroll.revalidate();
            JScrollBar sb = chatScroll.getVerticalScrollBar();
            sb.setValue(sb.getMaximum());
        });
    }

    /** 작업(runJob/connect)이 끝날 때까지 busy 를 보고 기다렸다가 onDone 실행. */
    private void convRun(Runnable trigger, Runnable onDone) {
        lastError = null;
        trigger.run();
        Timer t = new Timer(150, null);
        t.addActionListener(e -> { if (!busy) { t.stop(); onDone.run(); } });
        t.setInitialDelay(300);
        t.start();
    }

    /** 아래에서부터 채우는 뷰(내용이 짧으면 하단 정렬, 길면 스크롤). */
    private static final class ChatView extends JPanel implements Scrollable {
        ChatView(Component content) { super(new BorderLayout()); setOpaque(false); add(content, BorderLayout.SOUTH); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle v, int o, int d) { return 24; }
        public int getScrollableBlockIncrement(Rectangle v, int o, int d) { return o == SwingConstants.VERTICAL ? v.height : v.width; }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() {
            Container p = getParent();
            return (p instanceof JViewport) && p.getHeight() > getPreferredSize().height;
        }
    }

    /** 둥근 단색 배경 패널(선택적으로 테두리선). */
    private static final class RoundFill extends JPanel {
        final Color fill; final int arc; Color stroke;
        RoundFill(Color fill, int arc) { this.fill = fill; this.arc = arc; setOpaque(false); }
        RoundFill(Color fill, int arc, Color stroke) { this(fill, arc); this.stroke = stroke; }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc * 2, arc * 2);
            if (stroke != null) { g2.setColor(stroke); g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc * 2, arc * 2); }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 진행 단계 칩: 활성일 때만 둥근 배경. */
    private static final class RoundChip extends JLabel {
        Color fill;
        RoundChip(String t) { super(t, SwingConstants.CENTER); setOpaque(false); }
        @Override protected void paintComponent(Graphics g) {
            if (fill != null) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    /** JScrollPane 을 둥근 배경 블록으로 감싼다(뷰포트 투명 → 모서리까지 둥글게). */
    private JPanel roundScrollBox(JScrollPane sp, Color bg) {
        sp.setBorder(new EmptyBorder(0, 0, 0, 0));
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        RoundFill box = new RoundFill(bg, 15, LINE);
        box.setLayout(new BorderLayout());
        box.setBorder(new EmptyBorder(8, 10, 8, 10));
        box.add(sp, BorderLayout.CENTER);
        return box;
    }

    /** 둥근 테두리. */
    private static final class RoundLine extends javax.swing.border.AbstractBorder {
        final Color c; final int arc, th;
        RoundLine(Color c, int arc, int th) { this.c = c; this.arc = arc; this.th = th; }
        @Override public Insets getBorderInsets(Component cc) { return new Insets(th + 2, th + 2, th + 2, th + 2); }
        @Override public void paintBorder(Component cc, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setStroke(new BasicStroke(th));
            g2.setColor(c);
            g2.drawRoundRect(x + th, y + th, w - th * 2 - 1, h - th * 2 - 1, arc * 2, arc * 2);
            g2.dispose();
        }
    }

    // ---- 대화 흐름 ----

    private void convStart() {
        updateChips(0);
        aiSay("NBT Evo (iDrive 5·6) CarPlay 안심주행 패치예요. 목적지를 넣지 않아도 길안내 음성이 나오게 해드려요. "
                + "이 작업은 헤드유닛 고장 위험이 있고 책임은 본인에게 있어요. 차는 정차한 채로 시동(ACC)을 켜 주세요. (SSH 는 이미 열려 있어야 해요.) 준비됐나요?");
        choices(
                ch("네, 확인했어요", () -> { if (ackRisk != null) ackRisk.setSelected(true); if (ackPark != null) ackPark.setSelected(true); convConnMethod(); }),
                ch("아니요 (닫기)", () -> { })
        );
    }

    private void convConnMethod() {
        updateChips(1);
        aiSay("헤드유닛에 어떻게 연결할까요?");
        choices(
                ch("유선 (ENET 케이블)", () -> { connMode = DesktopNet.MODE_WIRED; styleModes(); convConnect(); }),
                ch("무선 (Wi-Fi OBD)", () -> { connMode = DesktopNet.MODE_WIRELESS; styleModes(); convConnect(); })
        );
    }

    private void convConnect() {
        if (testMode) {
            aiSay("테스트 모드예요. 실제 차량에는 연결하지 않고 연결된 것처럼 진행해요. 잠깐만요…");
            convRun(() -> runJob("테스트 연결", () -> { Thread.sleep(500); log("· (테스트) 헤드유닛 탐색…"); log("· (테스트) 연결 성공"); }),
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
            convRun(() -> runJob("테스트 진단", () -> { Thread.sleep(600); log("· (테스트) Connectivity 분석…"); log("· (테스트) 원본 상태 확인"); }),
                    () -> { aiSay("지금은 원본 상태예요(테스트). 패치하면 목적지 없이도 안내음이 나와요. 패치할까요?");
                            choices(ch("패치할게요", this::convPatch), ch("취소", () -> {})); });
            return;
        }
        aiSay("헤드유닛 상태를 확인할게요…");
        convRun(() -> runJob("진단", () -> engine.diagnose()), this::convAfterDiagnose);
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
            convRun(() -> runJob("테스트 패치", () -> { String[] s = {"· (테스트) 백업…","· (테스트) NOP 적용…","· (테스트) 교체…","· (테스트) 확인…"};
                        for (String x : s) { Thread.sleep(500); log(x); } log("✓ (테스트) 패치 완료"); }),
                    () -> { aiSay("패치가 끝났어요! ✓ (테스트) 재부팅하면 적용돼요."); convDone(); });
            return;
        }
        aiSay("패치를 시작할게요. 오른쪽 아래 로그를 봐 주세요…");
        convRun(() -> runJob("패치", () -> engine.patch(usbBackup != null && usbBackup.isSelected())), () -> {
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
            convRun(() -> runJob("테스트 재부팅", () -> { Thread.sleep(700); log("· (테스트) 앱 리셋 신호 전송"); }),
                    () -> { aiSay("재부팅을 보냈어요(테스트). 화면이 꺼졌다 돌아오면 끝이에요."); choices(ch("처음으로", this::convReset), ch("프로그램 종료", this::quitApp)); });
            return;
        }
        aiSay("헤드유닛을 재부팅할게요…");
        convRun(() -> runJob("재부팅", () -> engine.rebootViaSsh(engine.patchStarted)), () -> {
            aiSay(lastError == null ? "재부팅을 보냈어요. 화면이 꺼졌다 돌아오면 끝이에요." : "재부팅에 문제가 있었어요: " + lastError);
            choices(ch("처음으로", this::convReset), ch("프로그램 종료", this::quitApp));
        });
    }

    private void convRestore() {
        if (testMode) {
            aiSay("원래대로 되돌릴게요… (테스트)");
            convRun(() -> runJob("테스트 복원", () -> { Thread.sleep(700); log("· (테스트) 원본(.orig) 복원"); }),
                    () -> { aiSay("원본으로 되돌렸어요 ✓ (테스트)"); choices(ch("재부팅", this::convReboot), ch("처음으로", this::convReset)); });
            return;
        }
        aiSay("차량 안에 보관된 원본(.orig)으로 되돌릴게요…");
        convRun(() -> runJob("복원", () -> engine.restoreFromOrig()), () -> {
            aiSay(lastError == null ? "원본으로 되돌렸어요 ✓ 재부팅하면 반영돼요." : "복원 중 문제가 있었어요: " + lastError);
            choices(ch("재부팅", this::convReboot), ch("처음으로", this::convReset));
        });
    }

    private void convReset() {
        if (chatArea != null) chatArea.removeAll();
        curChoices = null;
        convStart();
    }

    private void quitApp() {
        int r = JOptionPane.showConfirmDialog(frame, "프로그램을 종료할까요?", "종료", JOptionPane.YES_NO_OPTION);
        if (r == JOptionPane.YES_OPTION) System.exit(0);
    }

    private boolean acked() {
        if (!ackRisk.isSelected() || !ackPark.isSelected()) { showPage(0); toast("'1 연결'의 시작 전 확인 항목을 체크해 주세요."); return false; }
        return true;
    }

    interface Job { void run() throws Exception; }

    private void runJob(String name, Job job) {
        if (busy) { toast("다른 작업이 진행 중입니다."); return; }
        busy = true; lastError = null;
        SwingUtilities.invokeLater(() -> setActionsEnabled(false));
        worker.execute(() -> {
            String fail = null;
            try { job.run(); }
            catch (Engine.Abort e) { fail = e.getMessage(); }
            catch (Throwable e) { fail = "오류: " + e.getClass().getSimpleName() + ": " + e.getMessage(); }
            lastError = fail;
            final String f = fail;
            final boolean dc = !engine.connected();
            SwingUtilities.invokeLater(() -> {
                busy = false;
                if (pressedBtn != null) { pressedBtn.setText(pressedText); pressedBtn = null; pressedText = null; }
                setActionsEnabled(true);
                progLabel.setText(f == null ? name + " 완료" : name + " 중단");
                if (dc) setConnected(false);
                if (f != null) { log("중단됨: " + f); error(name + " 중단", f); }
            });
        });
    }

    // ---------------------------------------------------------------- 앱 자체 업데이트 (GitHub 공개 릴리스, 로그인 불필요)

    private static final String EXE_NAME = "MINI-CarPlay-SafeDrive-Patch.exe";
    private JPanel updatePanel;
    private JLabel updateLabel;
    private volatile AppUpdate.Info pendingUpdate;

    private static String appVersion() { return System.getProperty("app.version", VERSION); }

    /** 설치된(jpackage) exe 로 돌 때의 빌드 번호. 개발 실행이면 -1(자동 업데이트 안 함). */
    private static int appBuild() {
        if (System.getProperty("jpackage.app-path") == null) return -1;
        String b = System.getProperty("app.build");   // 2.0 부터: 빌드 번호를 따로 받음(app.version 은 2.0.P)
        return AppUpdate.buildOf(b != null ? b : System.getProperty("app.version", ""));
    }

    private JPanel updatePanel() {
        updatePanel = new JPanel();
        updatePanel.setLayout(new BoxLayout(updatePanel, BoxLayout.X_AXIS));
        updatePanel.setBackground(BG);
        updatePanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        updatePanel.setBorder(new EmptyBorder(6, 0, 0, 0));
        updateLabel = label("", OKC, 13, true);
        JButton b = pill("지금 업데이트", OKC, 14f);
        b.setBorder(new EmptyBorder(9, 16, 9, 16));
        b.addActionListener(e -> onAppUpdate());
        actions.add(b);
        updatePanel.add(updateLabel);
        updatePanel.add(Box.createHorizontalStrut(10));
        updatePanel.add(b);
        updatePanel.add(Box.createHorizontalGlue());
        updatePanel.setVisible(false);
        return updatePanel;
    }

    private void checkAppUpdate(boolean manual) {
        final int cur = appBuild();
        if (cur <= 0) { if (manual) log("개발 실행(설치된 exe 아님)이라 자동 업데이트를 하지 않습니다."); return; }
        new Thread(() -> {
            try {
                AppUpdate.Info i = AppUpdate.check(AppUpdate.PC_PREFIX, cur, ".zip", "win64");
                if (i == null) { if (manual) log("최신 버전입니다 (v" + appVersion() + ")."); return; }
                pendingUpdate = i;
                SwingUtilities.invokeLater(() -> {
                    updateLabel.setText("새 버전 v" + i.version() + " 이 나왔습니다 (지금 v" + appVersion() + ").");
                    updatePanel.setVisible(true);
                    frame.revalidate();
                });
                log("새 앱 버전 v" + i.version() + " 이 있습니다 — 위의 '지금 업데이트'를 누르세요.");
            } catch (Exception e) {
                if (manual) log("업데이트 확인 실패: " + e.getMessage());
            }
        }, "update-check").start();
    }

    private void onAppUpdate() {
        final AppUpdate.Info i = pendingUpdate;
        if (i == null) { log("앱 업데이트 확인 중…"); checkAppUpdate(true); return; }
        final String appPath = System.getProperty("jpackage.app-path");
        if (appPath == null) { log("설치된 exe 로 실행할 때만 업데이트할 수 있습니다."); return; }
        runJob("앱 업데이트", () -> {
            File appDir = new File(appPath).getAbsoluteFile().getParentFile();
            log("새 버전 v" + i.version() + " 받는 중…");
            byte[] zip = AppUpdate.download(i, this::log);
            File tmpRoot = java.nio.file.Files.createTempDirectory("safedrive-update-").toFile();
            AppUpdate.unzip(zip, new File(tmpRoot, "new"));
            File newDir = findExeDir(new File(tmpRoot, "new"));
            if (newDir == null) throw new Engine.Abort("받은 zip 에 " + EXE_NAME + " 가 없습니다.");
            File bat = new File(tmpRoot, "update.bat");
            java.nio.file.Files.write(bat.toPath(), updaterScript(ProcessHandle.current().pid(), newDir, appDir, tmpRoot)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            log("받기 완료. 프로그램을 닫고 새 버전으로 바꾼 뒤 다시 엽니다…");
            savePrefs();
            new ProcessBuilder("cmd", "/c", "start", "", "/min", bat.getAbsolutePath()).directory(tmpRoot).start();
            Thread.sleep(800);
            System.exit(0);
        });
    }

    private static File findExeDir(File dir) {
        File[] ch = dir.listFiles();
        if (ch == null) return null;
        for (File f : ch) if (f.isFile() && f.getName().equalsIgnoreCase(EXE_NAME)) return dir;
        for (File f : ch) if (f.isDirectory()) { File r = findExeDir(f); if (r != null) return r; }
        return null;
    }

    /** 지금 프로그램이 끝나기를 기다렸다가 새 파일로 덮어쓰고 다시 실행하는 배치 파일. */
    static String updaterScript(long pid, File newDir, File appDir, File tmpRoot) {
        String src = newDir.getAbsolutePath(), dst = appDir.getAbsolutePath(), tmp = tmpRoot.getAbsolutePath();
        return String.join("\r\n",
                "@echo off",
                "chcp 65001 >nul",
                "title MINI CarPlay SafeDrive Patch update",
                "set /a n=0",
                ":wait",
                "tasklist /FI \"PID eq " + pid + "\" /FO CSV /NH 2>nul | findstr /C:\"\\\"" + pid + "\\\"\" >nul",
                "if not errorlevel 1 (",
                "  set /a n+=1",
                "  if %n% GEQ 60 goto copy",
                "  timeout /t 1 /nobreak >nul",
                "  goto wait",
                ")",
                ":copy",
                "robocopy \"" + src + "\" \"" + dst + "\" /E /R:10 /W:1 /NFL /NDL /NJH /NJS /NP >nul",
                "if errorlevel 8 (",
                "  echo Update copy failed. Check that the folder is writable, then run the update again.",
                "  pause",
                "  exit /b 1",
                ")",
                "start \"\" \"" + dst + "\\" + EXE_NAME + "\"",
                "rmdir /s /q \"" + tmp + "\\new\"",
                "(goto) 2>nul & del \"%~f0\"",
                "");
    }

    private void setActionsEnabled(boolean e) { for (JButton b : actions) b.setEnabled(e); }

    @Override public void log(String line) {
        SwingUtilities.invokeLater(() -> {
            logArea.append(ts.format(new Date()) + "  " + line + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    @Override public void step(String title) {
        log("▶ " + title);
        SwingUtilities.invokeLater(() -> { progLabel.setText(title); progBar.setIndeterminate(true); });
    }

    private long lastProg;
    @Override public void progress(String label, long done, long total) {
        long now = System.currentTimeMillis();
        if (now - lastProg < 150 && done < total) return;
        lastProg = now;
        SwingUtilities.invokeLater(() -> {
            progBar.setIndeterminate(false);
            progBar.setValue(total > 0 ? (int) (done * 1000 / total) : 0);
            progLabel.setText(total > 1000 ? String.format(Locale.KOREA, "%s %,d / %,d", label, done, total) : label);
        });
    }

    @Override public boolean confirm(String message) {
        // 버튼 클릭(화면 스레드)에서 부르면 바로 띄운다. invokeLater + 기다리기를 화면 스레드에서 하면 서로 기다려서
        // 프로그램이 멈췄다(패치·재부팅 버튼의 첫 확인 창 — 2026-12-05 PC 프리징).
        if (SwingUtilities.isEventDispatchThread())
            return JOptionPane.showConfirmDialog(frame, message, "주의", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
        final boolean[] r = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            r[0] = JOptionPane.showConfirmDialog(frame, message, "주의", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
            latch.countDown();
        });
        try { latch.await(); } catch (InterruptedException e) { return false; }
        return r[0];
    }

    private void toast(String s) { progLabel.setText(s); }
    private void info(String t, String m) { JOptionPane.showMessageDialog(frame, m, t, JOptionPane.INFORMATION_MESSAGE); }
    private void error(String t, String m) { JOptionPane.showMessageDialog(frame, m, t, JOptionPane.WARNING_MESSAGE); }

    // ---------------------------------------------------------------- 설정 저장

    private void loadPrefs() {
        host.setText("");   // IP 는 저장하지 않음: 프로그램을 열면 항상 빈칸(자동 탐색)
        prefs.remove("ip");  // 예전 버전이 저장한 IP 지우기
        port.setText(String.valueOf(prefs.getInt("port", 22)));
        user.setText(prefs.get("user", "root"));
        pass.setText(prefs.get("pw", DEFAULT_HU_PW));
        extra.setText(prefs.get("extra", ""));
        usbBackup.setSelected(prefs.getBoolean("usb", false));
        connMode = prefs.getInt("connmode", DesktopNet.MODE_WIRED);
        styleModes();
    }

    private void savePrefs() {
        prefs.remove("ip");
        prefs.putInt("port", port());
        prefs.put("user", user.getText().trim());
        prefs.put("pw", new String(pass.getPassword()));
        prefs.put("extra", extra.getText());
        prefs.putBoolean("usb", usbBackup != null && usbBackup.isSelected());
        prefs.putInt("connmode", connMode);
    }
}
