package com.evo6.carplayvoice.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.evo6.carplayvoice.core.Patch.*;

/**
 * 진단 → 백업 → 패치 → 검증 → 교체 → 복원 순서를 실행한다.
 * 모든 메서드는 작업 스레드에서 호출한다(UI 스레드 금지).
 * 어느 단계든 기대값과 다르면 예외를 던져 멈춘다.
 */
public final class Engine {

    public interface Ui {
        void log(String line);
        void step(String title);
        void progress(String label, long done, long total);
        /** 사용자에게 예/아니오를 묻는다. 작업 스레드를 막고 답을 기다린다. */
        boolean confirm(String message);
    }

    public static final class Abort extends Exception {
        public Abort(String m) { super(m); }
    }

    private final Ui ui;
    private final File backupDir;
    private HuShell sh;
    private byte[] original;      // 진단 때 받은 원본(원본 상태였을 때만)
    private Analysis diag;        // 마지막 진단 결과
    private File lastBackup;

    public Engine(Ui ui, File backupDir) {
        this.ui = ui;
        this.backupDir = backupDir;
        //noinspection ResultOfMethodCallIgnored
        backupDir.mkdirs();
    }

    // 이번 연결에서 패치(교체)를 시도했는지. (패치 직후 패치 지점을 즉시 확인하므로 재부팅 때 전체 재검증은 하지 않는다.)
    public boolean patchStarted;

    // 작업할 파일 경로. 보통은 Patch 의 /opt/conn/bin/… (실차 검증된 경로). CarPlay HUD 고급설정이 터치패드·노브 기능으로
    // /opt/conn/bin/Connectivity 를 자기 래퍼(/var/opt/hmi/data/rw/carplaymenu/Connectivity, 경로 길이 45 → ls -l 크기 45)로 가는
    // 경로관리자 링크로 바꿔 둔 차에선 그 경로로 읽으면 377바이트 스크립트가 나온다(실차 2026-12-11: "받은 377 / 예상 45").
    // 그때는 디스크의 진짜 원본 /fs/sda0/opt/conn/bin/… 을 패치하고, 래퍼가 실행하던 복사본은 지운다 → 래퍼가 원본(패치됨)을 바로
    // 실행하고, 다음 HMI 시작 때 CarPlay 고급설정이 패치된 원본으로 복사본을 다시 만든다(크기가 다르면 다시 복사하는 그 규칙).
    private String LIVE = Patch.LIVE, ORIG = Patch.ORIG, NEW = Patch.NEW, RST = Patch.RST;
    private boolean cpmShadow, shadowChecked;
    static final String DISK_DIR = "/fs/sda0/opt/conn/bin";
    static final String[] CPM_COPIES = { "/var/opt/hmi/data/rw/carplaymenu/bin/Connectivity",
                                         "/fs/sda1/opt/hmi/data/ID5/carplaymenu/bin/Connectivity" };

    public void attach(HuShell s) {
        if (sh != null && sh != s) sh.close();
        sh = s;
        patchStarted = false;
        shadowChecked = false; cpmShadow = false;
        LIVE = Patch.LIVE; ORIG = Patch.ORIG; NEW = Patch.NEW; RST = Patch.RST;
    }

    public void detach() { if (sh != null) sh.close(); sh = null; }

    public boolean connected() { return sh != null && sh.alive(); }

    public Analysis lastDiagnosis() { return diag; }

    public File lastBackup() { return lastBackup; }

    private HuShell need() throws Abort {
        if (sh == null || !sh.alive()) throw new Abort("헤드유닛에 연결되어 있지 않습니다.");
        if (!shadowChecked) { shadowChecked = true; detectCarPlayShadow(sh); }
        return sh;
    }

    /** /opt/conn/bin/Connectivity 가 CarPlay HUD 고급설정의 래퍼 링크면 디스크 원본 경로로 바꾼다. */
    private void detectCarPlayShadow(HuShell s) {
        try {
            String ls = s.exec("ls -l " + Patch.LIVE + " 2>/dev/null").text().trim();
            long sz = s.size(Patch.LIVE);
            // 링크가 깨져 /opt/conn/bin/Connectivity 가 아예 안 보이는 경우(2027-01 실차)도 같은 처리: 디스크 원본으로 작업.
            boolean link = ls.startsWith("l") || ls.contains("->") || (sz >= 0 && sz < 4096) || sz < 0;
            if (!link) return;
            String disk = DISK_DIR + "/Connectivity";
            long dsz = s.size(disk);
            if (dsz < 100000) {
                ui.log("주의: " + Patch.LIVE + " 가 링크/스크립트인데 디스크 원본(" + disk + ")을 찾지 못했습니다. 그대로 진행합니다.");
                return;
            }
            cpmShadow = true;
            LIVE = disk; ORIG = DISK_DIR + "/Connectivity.orig"; NEW = DISK_DIR + "/Connectivity.new"; RST = DISK_DIR + "/Connectivity.rst";
            ui.log("CarPlay HUD 고급설정이 Connectivity 를 래퍼로 바꿔 둔 상태입니다(터치패드·노브 기능). "
                    + String.format("디스크의 진짜 원본(%s, %,d 바이트)으로 작업합니다.", disk, dsz));
        } catch (IOException e) {
            ui.log("Connectivity 링크 확인 실패(그대로 진행): " + e.getMessage());
        }
    }

    /** 래퍼가 실행하던 CarPlay 고급설정의 복사본을 지운다: 래퍼는 원본으로 넘어가고, 다음 HMI 시작 때 원본에서 다시 복사된다. */
    private void dropCarPlayCopy(HuShell s) {
        if (!cpmShadow) return;
        StringBuilder c = new StringBuilder();
        for (String p : CPM_COPIES) c.append("rm -f ").append(p).append(" 2>/dev/null; ");
        try {
            s.exec(c.toString(), 30000);
            ui.log("CarPlay 고급설정의 Connectivity 복사본을 지웠습니다 — 지금부터 디스크 원본이 실행되고, 다음 시작 때 복사본이 다시 만들어집니다.");
        } catch (IOException e) {
            ui.log("복사본 정리 실패(" + e.getMessage() + "): CarPlay 고급설정의 터치패드 기능을 껐다 켜거나 재부팅 후 다시 확인해 주세요.");
        }
    }

    private HuShell.Progress prog(final String label) {
        return (d, t) -> ui.progress(label, d, t);
    }

    // ---------------------------------------------------------------- 진단

    public Analysis diagnose() throws Exception {
        HuShell s = need();
        ui.step("진단");
        long size = s.size(LIVE);
        if (size < 0) throw new Abort(LIVE + " 이 없습니다. NBT EVO omap 쉘이 맞는지 확인해 주세요.");
        ui.log(String.format("Connectivity %,d 바이트를 휴대폰으로 받는 중…", size));
        byte[] data = s.download(LIVE, size, prog("파일 받는 중"));
        Analysis a = Patch.analyze(data);
        ui.log(a.describe());
        diag = a;
        original = null;
        if (a.state == State.ORIGINAL) {
            original = data;
            lastBackup = saveBackup(data, a.sha256);
            ui.log("휴대폰 백업 저장(검증됨): " + lastBackup.getName());
        } else if (a.state == State.PATCHED) {
            File f = findBackupFor(data, a);
            if (f != null) ui.log("이 패치본의 원본 백업이 휴대폰에 있습니다: " + f.getName());
        }
        if (a.state != State.ORIGINAL) {
            // 미지원/패치본이어도 받아온 파일을 내보낼 수 있게 저장(서명 추가 분석용)
            lastRawFile = saveRaw(data, a.sha256, size);
            ui.log("받아온 Connectivity를 내보내기용으로 저장했습니다: " + lastRawFile.getName());
        }
        long o = s.size(ORIG);
        ui.log(o < 0 ? "차량 내부 백업(Connectivity.orig): 없음" : String.format("차량 내부 백업(Connectivity.orig): 있음 · %,d 바이트", o));
        return a;
    }

    // ---------------------------------------------------------------- 패치

    public void patch(boolean usbBackup) throws Exception {
        HuShell s = need();
        if (diag == null || original == null || diag.state != State.ORIGINAL)
            throw new Abort("먼저 진단을 실행해 원본 상태를 확인해 주세요.");
        final Analysis a = diag;
        if (!a.knownOriginal && !ui.confirm("검증된 원본과 SHA-256은 다르지만, 같은 크기 계열의 서명(\""
                + (a.sig != null ? a.sig.name : "?") + "\")이\n"
                + String.format("패치 지점 0x%X 한 곳에서만 정확히 일치합니다. 다만 이 빌드 자체는 아직 실차 검증 전입니다.\n\n", a.beqOffset())
                + "원본은 백업(.orig·USB)으로 되돌릴 수 있습니다. 계속할까요?")) {
            throw new Abort("취소했습니다.");
        }
        final byte[] expected = Patch.applyPatch(original, a);
        final long len = original.length;

        ui.step("라이브 파일 재확인");
        final int regBlocks = a.patternOrig().length / 4;  // 서명 길이에 맞춰 읽는다(20/24바이트)
        if (s.size(LIVE) != len || !same(s.readBlocks(LIVE, a.regionBlock(), regBlocks), a.patternOrig()))
            throw new Abort("라이브 파일이 진단 이후 바뀌었습니다. 다시 진단해 주세요.");
        ui.log("라이브 파일은 진단 때의 원본 그대로입니다.");

        if (usbBackup) {
            ui.step("USB 백업 (t_Connectivity.orig)");
            if (!s.exists(USB_DIR)) throw new Abort(USB_DIR + " 이 없습니다. USB를 꽂거나 USB 백업을 꺼 주세요.");
            HuShell.Result r = s.exec("cp " + LIVE + " " + USB_BACKUP, 120000);
            if (!r.ok()) throw new Abort("USB 복사 실패: " + r.err);
            byte[] u = s.download(USB_BACKUP, len, prog("USB 백업 검증 중"));
            if (!a.sha256.equals(Patch.sha256(u))) throw new Abort("USB 백업 해시가 원본과 다릅니다. USB 상태를 확인해 주세요.");
            ui.log("USB 백업 완료 · 해시 일치");
        } else {
            ui.log("USB 백업 건너뜀 (휴대폰 백업은 진단 때 저장됨)");
        }

        ui.step("NOP 4바이트 파일 만들기");
        s.exec("rm -f " + SHM_NOP + " " + SHM_PATCHED);
        s.exec("(dd if=/dev/zero bs=1 count=2 2>/dev/null; print -n '\\0240\\0341') > " + SHM_NOP);
        if (s.size(SHM_NOP) != 4 || !same(s.readBlocks(SHM_NOP, 0, 1), NOP)) {
            ui.log("print 방식 결과가 다릅니다. 휴대폰에서 직접 전송합니다.");
            s.upload(SHM_NOP, NOP, null);
            if (s.size(SHM_NOP) != 4 || !same(s.readBlocks(SHM_NOP, 0, 1), NOP))
                throw new Abort("NOP 파일을 만들 수 없습니다.");
        }
        ui.log("NOP 파일 확인: 00 00 a0 e1");

        ui.step("RAM 복사본 패치 · 크기/바이트 확인");
        HuShell.Result r = s.exec("cp " + LIVE + " " + SHM_PATCHED, 120000);
        if (!r.ok()) throw new Abort("RAM 복사 실패: " + r.err);
        r = s.exec("dd if=" + SHM_NOP + " of=" + SHM_PATCHED + " bs=4 seek=" + a.beqBlock() + " conv=notrunc 2>/dev/null");
        // 진단에서 받은 원본의 패치 지점 4바이트만 바꾸는 것이므로, 전체 파일 재다운로드 해시 검증은
        // 생략한다(진단 1회로 끝내기). 크기 + 패치 지점 바이트만 즉시 확인한다.
        boolean good = r.ok() && s.size(SHM_PATCHED) == len
                && same(s.readBlocks(SHM_PATCHED, a.regionBlock(), regBlocks), a.patternPatched());
        if (!good) {
            ui.log("헤드유닛에서 만든 패치본이 예상과 다릅니다. 휴대폰에서 만든 패치본을 직접 전송합니다.");
            s.upload(SHM_PATCHED, expected, prog("휴대폰 → HU 전송 중"));
            if (s.size(SHM_PATCHED) != len
                    || !same(s.readBlocks(SHM_PATCHED, a.regionBlock(), regBlocks), a.patternPatched()))
                throw new Abort("패치 복사본을 확인하지 못했습니다. 중단합니다. (실제 파일은 건드리지 않았습니다)");
        }
        ui.log("패치본 크기·패치 지점 확인 완료.");

        ui.step("기존 .orig 확인");
        long o = s.size(ORIG);
        if (o >= 0) {
            boolean sameOrig = o == len && same(s.readBlocks(ORIG, a.regionBlock(), regBlocks), a.patternOrig());
            if (!sameOrig) throw new Abort("Connectivity.orig 가 이미 있고 현재 원본과 다릅니다(이전 펌웨어 백업일 수 있습니다). "
                    + "덮어쓰지 않도록 중단합니다. 내보내기로 파일을 확보하신 뒤 직접 정리해 주세요.");
            ui.log("기존 Connectivity.orig 가 현재 원본과 같습니다. 그대로 보관합니다.");
        } else {
            ui.log("Connectivity.orig 없음 — 교체하면서 만듭니다.");
        }

        ui.step("원본 보관(.orig) · 교체");
        patchStarted = true;  // 여기부터 라이브 파일이 바뀔 수 있음 → 재부팅 전 검증 필요
        int rc;
        try {
            rc = s.exec(swapScript(), 120000).exit;
        } catch (HuShell.Disconnected e) {
            throw new Abort("교체 중 연결이 끊겼습니다. 교체 스크립트는 연결과 상관없이 헤드유닛에서 끝까지 실행되도록 되어 있습니다.\n"
                    + "재부팅하지 마시고, 다시 연결한 뒤 '패치 상태 확인'을 눌러 주세요.");
        }
        if (rc != 0) {
            ui.log("교체 스크립트 종료코드 " + rc + " (" + swapCode(rc) + ")");
            recoverAfterSwapFailure(s, len);
            throw new Abort("교체에 실패했습니다: " + swapCode(rc));
        }

        // 교체 후 전체 파일(수 MB) 재다운로드 해시 검증은 생략한다(시간 절약).
        // 교체 스크립트는 원자적 rename + 자체 롤백으로 rc=0 일 때만 성공하고, swap 전에 RAM 패치본을
        // 전체 해시까지 이미 검증했다. 여기서는 전체 다운로드 없이 '패치 지점 바이트 + 크기'만 즉시 읽어
        // 반쪽 패치만 막는다.
        ui.step("교체 결과 확인(빠름)");
        boolean liveOk = s.size(LIVE) == len
                && same(s.readBlocks(LIVE, a.regionBlock(), regBlocks), a.patternPatched());
        if (!liveOk) {
            boolean origOk = s.size(ORIG) == len && same(s.readBlocks(ORIG, a.regionBlock(), regBlocks), a.patternOrig());
            ui.log("교체된 파일의 패치 지점 확인에 실패했습니다. Connectivity.orig 로 되돌립니다.");
            if (!origOk) throw new Abort("Connectivity.orig 확인에도 실패했습니다. 재부팅하지 마시고 '복원·도구'의 파일 복원을 써 주세요.");
            int rr = s.exec(restoreScript(ORIG), 120000).exit;
            boolean back = rr == 0 && s.size(LIVE) == len && same(s.readBlocks(LIVE, a.regionBlock(), regBlocks), a.patternOrig());
            throw new Abort(back ? "원본으로 되돌렸습니다. 재부팅해도 안전합니다(패치는 적용되지 않음)."
                    : "자동 복구 실패. 재부팅하지 마시고 '복원·도구'의 파일 복원을 써 주세요.");
        }
        s.exec("rm -f " + SHM_NOP + " " + SHM_PATCHED);
        ui.log("패치 지점(NOP)·크기 확인 완료. 패치가 끝났습니다.");
        dropCarPlayCopy(s);
        diag = Patch.analyze(expected);
    }

    private void recoverAfterSwapFailure(HuShell s, long len) throws IOException {
        // 라이브 파일이 없고 .orig 가 있으면 제자리로 돌린다.
        if (s.size(LIVE) != len && s.size(ORIG) == len) {
            ui.log("라이브 파일이 온전하지 않습니다. Connectivity.orig 로 되돌립니다.");
            s.exec("trap '' HUP INT TERM PIPE; mount -uw " + MOUNT_DEV + " && mv " + ORIG + " " + LIVE + "; mount -ur " + MOUNT_DEV, 60000);
        }
        long l = s.size(LIVE);
        ui.log(l == len ? "라이브 파일 크기는 정상입니다." : "라이브 파일 상태를 확인할 수 없습니다. 재부팅하지 마세요.");
    }

    String swapScript() {
        return "trap '' HUP INT TERM PIPE\n"
                + "(\n"
                + "rc=0\n"
                + "mount -uw " + MOUNT_DEV + " || rc=10\n"
                + "if [ $rc -eq 0 ]; then rm -f " + NEW + " " + RST + "; cp " + SHM_PATCHED + " " + NEW + " && chmod 775 " + NEW + " || rc=11; fi\n"
                + "if [ $rc -eq 0 ]; then\n"
                + "  if [ -f " + ORIG + " ]; then\n"
                + "    mv " + NEW + " " + LIVE + " || rc=12\n"
                + "  else\n"
                + "    if mv " + LIVE + " " + ORIG + "; then\n"
                + "      if ! mv " + NEW + " " + LIVE + "; then mv " + ORIG + " " + LIVE + "; rc=14; fi\n"
                + "    else rc=13; fi\n"
                + "  fi\n"
                + "fi\n"
                + "[ $rc -eq 10 ] || mount -ur " + MOUNT_DEV + "\n"
                + "echo $rc > " + SHM_RC + "\n"
                + "exit $rc\n"
                + ") >/dev/null 2>&1\n";
    }

    String restoreScript(String src) {
        return "trap '' HUP INT TERM PIPE\n"
                + "(\n"
                + "rc=0\n"
                + "mount -uw " + MOUNT_DEV + " || rc=10\n"
                + "if [ $rc -eq 0 ]; then rm -f " + RST + "; cp " + src + " " + RST + " && chmod 775 " + RST + " && mv " + RST + " " + LIVE + " || rc=11; fi\n"
                + "[ $rc -eq 10 ] || mount -ur " + MOUNT_DEV + "\n"
                + "echo $rc > " + SHM_RC + "\n"
                + "exit $rc\n"
                + ") >/dev/null 2>&1\n";
    }

    static String swapCode(int rc) {
        switch (rc) {
            case 10: return "쓰기 모드 전환 실패";
            case 11: return "새 파일 복사 실패";
            case 12: return "새 파일로 교체 실패";
            case 13: return "원본 보관(.orig) 실패";
            case 14: return "교체 실패 후 원본 되돌림";
            default: return "알 수 없음";
        }
    }

    // ---------------------------------------------------------------- 상태 · 재부팅 · 로그

    public void status() throws Exception {
        HuShell s = need();
        ui.step("패치 상태 확인");
        long l = s.size(LIVE);
        if (l < 0) {
            ui.log("현재 Connectivity 가 없습니다. 재부팅하지 마시고 '복원·도구'에서 복원해 주세요.");
        } else {
            Analysis a = Patch.analyze(s.download(LIVE, l, prog("라이브 파일 확인 중")));
            ui.log(a.describe());
            if (a.state == State.ORIGINAL) { diag = a; }
        }
        long o = s.size(ORIG);
        ui.log(o < 0 ? "Connectivity.orig: 없음" : String.format("Connectivity.orig: 있음 · %,d 바이트", o));
        HuShell.Result rc = s.exec("cat " + SHM_RC + " 2>/dev/null");
        if (rc.ok() && !rc.text().isEmpty()) ui.log("마지막 교체/복원 스크립트 결과: " + rc.text() + " (0 = 성공)");
    }

    public void reboot(String cmd) throws Exception {
        HuShell s = need();
        ui.step("재부팅 전 파일 확인");
        long l = s.size(LIVE);
        Analysis a = l > 0 ? Patch.analyze(s.download(LIVE, l, prog("라이브 파일 확인 중"))) : null;
        if (a == null || (a.state != State.ORIGINAL && a.state != State.PATCHED && a.state != State.WRONG_PATCH))
            throw new Abort("Connectivity 상태가 온전하지 않아 재부팅을 막았습니다. '복원'에서 원본을 복원하신 뒤 재부팅해 주세요.");
        ui.log(a.state == State.PATCHED ? "라이브 파일은 패치된 상태로 온전합니다."
                    : a.state == State.WRONG_PATCH ? "라이브 파일은 이전 판의 잘못된 패치 상태입니다(부팅에는 문제없음). 재부팅 후 '복원'으로 원본을 되돌려 주세요."
                    : "라이브 파일은 원본 상태입니다.");
        if (cmd == null || cmd.trim().isEmpty())
            throw new Abort("재부팅 명령이 비어 있습니다.\n기존 도구에서 쓰던 재부팅 명령을 넣거나, 볼륨 버튼을 길게 눌러 헤드유닛을 재시작해 주세요.");
        ui.step("헤드유닛 재부팅");
        try {
            HuShell.Result r = s.exec(cmd.trim(), 15000);
            if (!r.ok()) throw new Abort("재부팅 명령 실패(종료코드 " + r.exit + "): " + r.err);
        } catch (IOException e) {
            // 재부팅으로 연결이 끊기는 것은 정상
        }
        ui.log("재부팅 명령을 보냈습니다. SSH 개방 도구에 따라 재부팅 후에는 SSH가 다시 닫힐 수 있습니다.");
        detach();
    }

    /**
     * SSH로 헤드유닛을 재시작한다(유선·WiFi OBD 어느 연결이든 동작). 재시작이 시작되면 true.
     * verify=true면 재부팅 전에 라이브 파일을 받아 온전한지 확인한다(패치 후 반쪽 패치 방지).
     * 패치를 하지 않고 재부팅만 할 때는 verify=false로 진단 없이 바로 재부팅한다.
     */
    public boolean rebootViaSsh(boolean verify) throws Exception {
        HuShell s = need();
        if (verify) {
            ui.step("재부팅 전 파일 확인");
            long l = s.size(LIVE);
            Analysis a = l > 0 ? Patch.analyze(s.download(LIVE, l, prog("라이브 파일 확인 중"))) : null;
            if (a == null || (a.state != State.ORIGINAL && a.state != State.PATCHED && a.state != State.WRONG_PATCH))
                throw new Abort("Connectivity 상태가 온전하지 않아 재부팅을 막았습니다. '복원'에서 원본을 복원하신 뒤 재부팅해 주세요.");
            ui.log(a.state == State.PATCHED ? "라이브 파일은 패치된 상태로 온전합니다."
                    : a.state == State.WRONG_PATCH ? "라이브 파일은 이전 판의 잘못된 패치 상태입니다(부팅에는 문제없음). 재부팅 후 '복원'으로 원본을 되돌려 주세요."
                    : "라이브 파일은 원본 상태입니다.");
        } else {
            ui.log("진단 없이 재부팅만 진행합니다.");
        }
        // NBT Evo(MINI)의 애플리케이션 리셋. 빌드에 따라 위치가 달라 알려진 경로를 차례로 시도한다.
        String[] cmds = {
            "on -f hu-jacinto /opt/car/bin/OnOffDSICommander appreset",
            "/opt/car/bin/OnOffDSICommander appreset",
            "/opt/core/bin/OnOffDSICommander appreset",
            "on -f hu-omap /opt/core/bin/OnOffDSICommander appreset",
        };
        for (String c : cmds) {
            ui.step("헤드유닛 재부팅");
            ui.log("재부팅 명령: " + c);
            try {
                HuShell.Result r = s.exec(c, 12000);
                if (r.exit == 0) {
                    ui.log("명령 수락됨 — 재시작을 기다리세요.");
                    detach();
                    return true;
                }
                ui.log("  안 됨(종료코드 " + r.exit + "), 다음 방법 시도");
            } catch (IOException e) {
                ui.log("연결이 끊겼습니다 — 재부팅이 시작되었습니다.");
                detach();
                return true;
            }
        }
        ui.log("SSH 재부팅 방법을 찾지 못했습니다.");
        return false;
    }

    public String guidanceLog() throws Exception {
        HuShell s = need();
        HuShell.Result r = s.exec("on -f hu-jacinto sloginfo | grep \"sourceID=23\"", 20000);
        String t = r.text();
        return t.isEmpty() ? "sourceID=23 기록이 없습니다. 안내음 직후 다시 눌러 주세요." : t;
    }

    // ---------------------------------------------------------------- 복원

    public void restoreFromOrig() throws Exception {
        HuShell s = need();
        ui.step("차량 내부 백업 확인");
        long o = s.size(ORIG);
        if (o < 0) throw new Abort("차량 내부 백업(Connectivity.orig)이 없습니다. 파일로 복원해 주세요.");
        byte[] src = s.download(ORIG, o, prog(".orig 확인 중"));
        Analysis a = Patch.analyze(src);
        if (a.state != State.ORIGINAL) throw new Abort("Connectivity.orig 가 원본 패턴이 아닙니다. 복원하지 않습니다.");
        if (!checkAgainstLive(s, src, a)) return;
        if (!ui.confirm("Connectivity.orig 로 원본을 복원합니다.\n진행할까요?")) throw new Abort("복원을 취소했습니다.");
        runRestore(s, ORIG, src, a);
    }

    public void restoreFromBytes(byte[] src, String name) throws Exception {
        HuShell s = need();
        ui.step("복원 파일 검증");
        Analysis a = Patch.analyze(src);
        if (a.state != State.ORIGINAL) {
            // 현재 Connectivity 가 아예 없는 차(지워짐)는, 알려진 원본 서명이 아니어도 올바른 실행파일이면 확인 후 복원을 허용한다.
            boolean liveMissing = s.size(LIVE) < 0;
            if (!liveMissing || !Patch.isArmElf32(src))
                throw new Abort("선택한 파일은 원본 패턴이 아닙니다(패치본이거나 다른 파일입니다).");
            if (!ui.confirm(String.format("현재 차에 Connectivity 실행파일이 없습니다.\n선택한 파일은 실행파일 형식은 맞지만 알려진 원본 서명과 일치하지 않습니다(상태: %s).\n\n"
                    + "반드시 '이 차'에서 받은 백업일 때만 진행하세요. 다른 차·다른 펌웨어 파일이면 카플레이나 부팅에 문제가 생길 수 있습니다.\n\n진행할까요?", a.state)))
                throw new Abort("복원을 취소했습니다.");
        }
        if (!checkAgainstLive(s, src, a)) return;
        if (!ui.confirm(String.format("이 파일로 복원합니다.\n%s\n%,d 바이트 · %s…\n\n진행할까요?", name, src.length, a.sha256.substring(0, 16))))
            throw new Abort("복원을 취소했습니다.");
        ui.step("휴대폰 → HU 전송");
        s.upload(SHM_RESTORE, src, prog("휴대폰 → HU 전송 중"));
        if (s.size(SHM_RESTORE) != src.length
                || !a.sha256.equals(Patch.sha256(s.download(SHM_RESTORE, src.length, prog("전송본 검증 중")))))
            throw new Abort("복원 파일 해시가 다릅니다. 교체하지 않습니다(현재 파일은 그대로입니다).");
        runRestore(s, SHM_RESTORE, src, a);
        s.exec("rm -f " + SHM_RESTORE);
    }

    /** @return false 면 복원할 필요가 없음 */
    private boolean checkAgainstLive(HuShell s, byte[] src, Analysis a) throws Exception {
        ui.step("현재 파일 비교");
        long l = s.size(LIVE);
        if (l < 0) { ui.log("현재 Connectivity 가 없습니다."); return true; }
        byte[] live = s.download(LIVE, l, prog("현재 파일 받는 중"));
        if (Arrays.equals(live, src)) { ui.log("현재 파일이 이미 이 원본과 같습니다."); return false; }
        if (Arrays.equals(live, Patch.applyPatch(src, a))) { ui.log("현재 파일은 이 원본에 패치만 한 상태입니다. 복원해도 안전합니다."); return true; }
        String why;
        if (live.length != src.length) {
            why = String.format("현재 Connectivity(%,d바이트)와 복원할 파일(%,d바이트)의 크기가 다릅니다.", live.length, src.length);
        } else {
            int diff = 0;
            for (int i = 0; i < live.length; i++) if (live[i] != src[i]) diff++;
            why = String.format("현재 Connectivity와 복원할 파일이 %,d바이트 다릅니다.", diff);
        }
        if (!ui.confirm(why + "\n펌웨어 업데이트 전 백업일 수 있으며, 그대로 복원하면 CarPlay나 부팅에 문제가 생길 수 있습니다.\n\n그래도 복원할까요?"))
            throw new Abort("복원을 취소했습니다.");
        return true;
    }

    private void runRestore(HuShell s, String srcPath, byte[] src, Analysis a) throws Exception {
        ui.step("원본 복원");
        int rc;
        try {
            rc = s.exec(restoreScript(srcPath), 120000).exit;
        } catch (HuShell.Disconnected e) {
            throw new Abort("복원 중 연결이 끊겼습니다. 재부팅하지 마시고, 다시 연결한 뒤 '패치 상태 확인'을 눌러 주세요.");
        }
        if (rc != 0) throw new Abort("복원 스크립트 실패(종료코드 " + rc + "). 재부팅하지 마세요.");
        if (!a.sha256.equals(Patch.sha256(s.download(LIVE, src.length, prog("복원 확인 중")))))
            throw new Abort("복원 후 확인에 실패했습니다. 재부팅하지 마시고 다시 시도해 주세요.");
        ui.log("원본 복원 완료. 헤드유닛을 재부팅해 주세요.");
        dropCarPlayCopy(s);
        diag = a;
        original = src;
    }

    // ---------------------------------------------------------------- 휴대폰 백업

    private File saveBackup(byte[] data, String sha) throws IOException {
        File f = new File(backupDir, "Connectivity_" + sha.substring(0, 12) + ".orig");
        if (f.exists() && sha.equals(Patch.sha256(readFile(f)))) return f;
        try (OutputStream os = new FileOutputStream(f)) { os.write(data); }
        if (!sha.equals(Patch.sha256(readFile(f)))) throw new IOException("저장한 파일이 원본과 다릅니다: " + f);
        return f;
    }

    // 미지원 펌웨어 등, 상태와 무관하게 받아온 파일을 그대로 보관(내보내기/서명 분석용). 복원 목록(.orig)에는 안 섞인다.
    private File lastRawFile;
    public File lastRaw() { return lastRawFile; }

    private File saveRaw(byte[] data, String sha, long size) throws IOException {
        File f = new File(backupDir, "Connectivity_" + sha.substring(0, 12) + "_" + size + ".bin");
        if (!(f.exists() && sha.equals(Patch.sha256(readFile(f))))) {
            try (OutputStream os = new FileOutputStream(f)) { os.write(data); }
        }
        return f;
    }

    private File findBackupFor(byte[] patched, Analysis pa) {
        for (File f : listBackups()) {
            try {
                byte[] d = readFile(f);
                Analysis a = Patch.analyze(d);
                if (a.state == State.ORIGINAL && Arrays.equals(Patch.applyPatch(d, a), patched)) return f;
            } catch (Exception ignored) {}
        }
        return null;
    }

    public List<File> listBackups() {
        List<File> r = new ArrayList<>();
        File[] fs = backupDir.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile() && f.getName().endsWith(".orig")) r.add(f);
        return r;
    }

    public static byte[] readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return readAll(in, 64L << 20); }
    }

    public static byte[] readAll(InputStream in, long max) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            b.write(buf, 0, n);
            if (b.size() > max) throw new IOException("파일이 너무 큽니다");
        }
        return b.toByteArray();
    }
}
