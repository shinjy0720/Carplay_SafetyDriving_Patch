package com.evo6.carplayvoice.core;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/** 헤드유닛 SSH 세션. 명령 실행, 파일 받기(cat), 파일 보내기(cat >). */
public final class HuShell {

    public static final class Result {
        public final int exit;
        public final byte[] out;
        public final String err;
        public Result(int exit, byte[] out, String err) { this.exit = exit; this.out = out; this.err = err; }
        public String text() { return Patch.latin1(out).trim(); }
        public boolean ok() { return exit == 0; }
    }

    /** 연결이 끊긴 경우. 위험 구간에서는 상위에서 따로 처리한다. */
    public static final class Disconnected extends IOException {
        public Disconnected(String m, Throwable c) { super(m, c); }
    }

    public interface Progress { void bytes(long done, long total); }

    /** 실제 명령 실행 계층. 앱은 SSH(JSch), 테스트는 로컬 셸을 쓴다. */
    public interface Backend {
        Result run(String cmd, byte[] stdin, Progress prog, long expectOut, long idleTimeoutMs) throws IOException;
        boolean alive();
        void close();
    }

    private final Backend be;
    public final String host;

    public HuShell(Backend be, String host) { this.be = be; this.host = host; }

    public static HuShell connect(String host, int port, String user, final String pass,
                                  SocketFactory sf, int timeoutMs) throws JSchException {
        return connect(host, port, user, pass, null, sf, timeoutMs);
    }

    /** @param privateKeys OpenSSH/PEM 형식 개인키들(없으면 null). 공개키 인증을 먼저 시도한다. */
    public static HuShell connect(String host, int port, String user, final String pass, java.util.List<byte[]> privateKeys,
                                  SocketFactory sf, int timeoutMs) throws JSchException {
        JSch jsch = new JSch();
        if (privateKeys != null) {
            int i = 0;
            for (byte[] k : privateKeys) jsch.addIdentity("key" + (i++), k.clone(), null, null);
        }
        Session s = jsch.getSession(user, host, port);
        // 비밀번호는 실제로 입력했을 때만 쓴다. 빈 문자열을 password 인증으로 보내면
        // 자격증명 없이 받는(none) 헤드유닛에서 오히려 거절되므로, 그럴 땐 none 인증을 쓴다.
        boolean havePass = pass != null && !pass.isEmpty();
        if (havePass) { s.setPassword(pass); s.setUserInfo(new PwInfo(pass)); }
        Properties p = new Properties();
        p.put("StrictHostKeyChecking", "no");
        // none(자격증명 없이) → 키 → 키보드 → 비밀번호 순으로 시도한다.
        // 많은 QNX 헤드유닛은 root 로그인에 비밀번호를 요구하지 않아 none 으로 들어간다.
        p.put("PreferredAuthentications", havePass
                ? "none,publickey,keyboard-interactive,password"
                : "none,publickey,keyboard-interactive");
        p.put("enable_auth_none", "yes");
        // 오래된 SSH 서버는 RSA 키 서명에 ssh-rsa(SHA-1)만 받는다.
        p.put("PubkeyAcceptedAlgorithms", JSch.getConfig("PubkeyAcceptedAlgorithms") + ",ssh-rsa");
        // 헤드유닛 SSH 서버가 오래된 알고리즘만 지원할 수 있어 뒤쪽에 덧붙인다.
        p.put("kex", JSch.getConfig("kex") + ",diffie-hellman-group14-sha1,diffie-hellman-group-exchange-sha1,diffie-hellman-group1-sha1");
        p.put("server_host_key", JSch.getConfig("server_host_key") + ",ssh-rsa,ssh-dss");
        String ciphers = ",aes128-cbc,aes192-cbc,aes256-cbc,3des-cbc";
        p.put("cipher.s2c", JSch.getConfig("cipher.s2c") + ciphers);
        p.put("cipher.c2s", JSch.getConfig("cipher.c2s") + ciphers);
        p.put("mac.s2c", JSch.getConfig("mac.s2c") + ",hmac-sha1,hmac-md5");
        p.put("mac.c2s", JSch.getConfig("mac.c2s") + ",hmac-sha1,hmac-md5");
        s.setConfig(p);
        if (sf != null) s.setSocketFactory(sf);
        s.setServerAliveInterval(5000);
        s.setServerAliveCountMax(4);
        s.connect(timeoutMs);
        s.setTimeout(30000);
        return new HuShell(new JschBackend(s), host);
    }

    public boolean alive() { return be.alive(); }

    public void close() { try { be.close(); } catch (Exception ignored) {} }

    public Result exec(String cmd) throws IOException { return exec(cmd, null, null, 0, 60000); }

    public Result exec(String cmd, long idleTimeoutMs) throws IOException { return exec(cmd, null, null, 0, idleTimeoutMs); }

    /**
     * @param stdin 보낼 데이터(없으면 null). 다 보내면 EOF를 보낸다.
     * @param expectOut 받을 것으로 예상되는 크기(진행률 표시용, 0이면 모름)
     * @param idleTimeoutMs 이 시간 동안 아무 데이터도 오가지 않으면 실패
     */
    public Result exec(String cmd, byte[] stdin, Progress prog, long expectOut, long idleTimeoutMs) throws IOException {
        return be.run(wrap(cmd), stdin, prog, expectOut, idleTimeoutMs);
    }

    // ------------------------------------------------------------------ 대상 노드
    // 대부분 차는 SSH 가 붙은 노드에 /opt/conn/bin/Connectivity 가 바로 보인다. 그런데 SSH 노드와 Connectivity 노드가
    // 다른 차가 있어(2027-01 실차: .99/.119 둘 다 로그인은 되는데 파일이 안 보임), 그때는 "on -f <노드>" 로 넘어가
    // 모든 명령을 그 노드에서 돌린다. 이미 "on -f" 로 시작하는 명령(재부팅 등)은 그대로 둔다.

    private volatile String node = "";

    /** 명령을 돌릴 노드("" = SSH 가 붙은 노드). */
    public String node() { return node; }

    private String wrap(String cmd) {
        String n = node;
        if (n.isEmpty() || cmd.startsWith("on -f ")) return cmd;
        return "on -f " + n + " /bin/sh -c " + q(cmd);
    }

    /** 감싸지 않고 SSH 가 붙은 노드에서 그대로 실행. */
    private Result raw(String cmd) throws IOException { return be.run(cmd, null, null, 0, 30000); }

    /**
     * 폴더 dir 이 있는 노드를 찾아 대상 노드로 정한다(지금 노드 → hu-jacinto → hu-omap). 실행파일이 지워진 차에서
     * 복원만이라도 할 수 있게 접속하기 위함.
     */
    public boolean locateDir(String dir) throws IOException {
        node = "";
        if (raw("ls -d " + q(dir) + " >/dev/null 2>&1").ok()) return true;
        for (String n : new String[]{"hu-jacinto", "hu-omap"})
            if (raw("on -f " + n + " ls -d " + q(dir) + " >/dev/null 2>&1").ok()) { node = n; return true; }
        return false;
    }

    /**
     * path 가 보이는 노드를 찾는다: 지금 노드 → hu-jacinto → hu-omap. 찾으면 그 노드를 대상으로 정하고 true.
     * 못 찾으면 노드 정보(uname, /opt/conn/bin, /net)를 log 로 남기고 false.
     */
    public boolean locate(String path, java.util.function.Consumer<String> log) throws IOException {
        node = "";
        if (raw("ls " + q(path) + " >/dev/null 2>&1").ok()) return true;
        for (String n : new String[]{"hu-jacinto", "hu-omap"}) {
            if (raw("on -f " + n + " ls " + q(path) + " >/dev/null 2>&1").ok()) {
                node = n;
                if (log != null) log.accept(host + " — 이 노드엔 없고 " + n + " 에 있음 → 이후 명령은 " + n + " 에서 실행");
                return true;
            }
        }
        if (log != null) {
            // 파이프(head/grep/tr) 없이 명령을 하나씩 돌리고 stdout+stderr+종료코드를 모두 남긴다(자르기·거르기는 여기서).
            // 2027-01 실차: 파이프를 쓴 진단은 echo 외엔 전부 빈 출력이었다(PATH 에 head/grep/tr 이 없을 수 있음).
            String[][] probes = {
                    {"env", "echo PATH=$PATH; echo SHELL=$SHELL; echo node=$(uname -n); echo hu_date=$(date)"},
                    {"ls LIVE", "ls -l " + q(path) + "; echo rc=$?"},
                    {"/bin/ls LIVE", "/bin/ls -l " + q(path) + "; echo rc=$?"},
                    {"opt", "ls /opt; echo rc=$?"},
                    {"opt/conn", "ls -l /opt/conn; echo rc=$?"},
                    {"opt/conn/bin", "ls -l /opt/conn/bin; echo rc=$?"},
                    {"bin 최근변경", "ls -lt /opt/conn/bin; echo rc=$?"},
                    {"conn 최근변경", "ls -lt /opt/conn; echo rc=$?"},
                    {"fs", "ls /fs; echo rc=$?"},
                    {"디스크 원본", "ls -l /fs/sda0/opt/conn/bin/Connectivity*; echo rc=$?"},
                    {"고급설정 래퍼", "ls -l /var/opt/hmi/data/rw/carplaymenu/Connectivity /var/opt/hmi/data/rw/carplaymenu/bin/Connectivity /fs/sda1/opt/hmi/data/ID5/carplaymenu/bin/Connectivity; echo rc=$?"},
                    {"which", "which ls head grep sed dd cat; echo rc=$?"},
            };
            for (String[] p : probes) {
                try {
                    Result r = raw(p[1]);
                    String all = (Patch.latin1(r.out) + "\n" + (r.err == null ? "" : r.err)).trim();
                    int n = 0;
                    for (String ln : all.split("\n")) {
                        if (ln.trim().isEmpty()) continue;
                        if (++n > 12) { log.accept("  [" + host + "] " + p[0] + ": …"); break; }
                        log.accept("  [" + host + "] " + p[0] + ": " + ln.trim());
                    }
                    if (n == 0) log.accept("  [" + host + "] " + p[0] + ": (출력 없음, exit " + r.exit + ")");
                } catch (Exception e) { log.accept("  [" + host + "] " + p[0] + ": 실패 " + e.getMessage()); }
            }
            try {
                Result r = raw("pidin arg");
                int n = 0;
                for (String ln : Patch.latin1(r.out).split("\n"))
                    if (ln.toLowerCase(java.util.Locale.ROOT).contains("onnectiv") && ++n <= 5) log.accept("  [" + host + "] proc: " + ln.trim());
                if (n == 0) log.accept("  [" + host + "] proc: Connectivity 프로세스 안 보임 (pidin 출력 " + (r.out == null ? 0 : r.out.length) + "바이트, exit " + r.exit + ")");
            } catch (Exception e) { log.accept("  [" + host + "] proc: 실패 " + e.getMessage()); }
        }
        if (false) {
            try {
                // 경로가 다른 차를 위해: 실행 중인 Connectivity 의 실제 경로(pidin arg), /opt·/opt/conn·/fs 구조를 남긴다.
                Result r = raw("echo node=$(uname -n); echo '--proc:'; pidin arg 2>&1 | grep -i connectiv | head -n 5;"
                        + " echo '--opt:'; ls /opt 2>&1 | tr '\\n' ' '; echo; echo '--conn:'; ls -l /opt/conn 2>&1 | head -n 8;"
                        + " echo '--bin:'; ls -l /opt/conn/bin 2>&1 | head -n 8; echo '--fs:'; ls /fs 2>&1 | tr '\\n' ' '; echo;"
                        + " echo '--find:'; ls -l /fs/*/opt/conn/bin/Connectivity* /fs/*/conn/bin/Connectivity* 2>&1 | head -n 6");
                for (String ln : Patch.latin1(r.out).split("\n")) if (!ln.trim().isEmpty()) log.accept("  [" + host + "] " + ln.trim());
            } catch (Exception ignored) {}
        }
        return false;
    }

    private static final class JschBackend implements Backend {
    private final Session session;
    JschBackend(Session s) { session = s; }
    public boolean alive() { return session.isConnected(); }
    public void close() { session.disconnect(); }
    public Result run(String cmd, byte[] stdin, Progress prog, long expectOut, long idleTimeoutMs) throws IOException {
        if (!session.isConnected()) throw new Disconnected("헤드유닛에 연결되어 있지 않습니다.", null);
        ChannelExec ch = null;
        try {
            ch = (ChannelExec) session.openChannel("exec");
            ch.setCommand(cmd);
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            ch.setErrStream(err);
            InputStream in = ch.getInputStream();
            OutputStream os = stdin != null ? ch.getOutputStream() : null;
            ch.connect(15000);
            if (stdin != null) {
                int off = 0;
                while (off < stdin.length) {
                    int n = Math.min(32768, stdin.length - off);
                    os.write(stdin, off, n);
                    off += n;
                    if (prog != null) prog.bytes(off, stdin.length);
                }
                os.flush();
                os.close();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(expectOut > 0 ? (int) expectOut + 64 : 1024);
            byte[] buf = new byte[32768];
            long last = System.currentTimeMillis();
            while (true) {
                boolean got = false;
                while (in.available() > 0) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    got = true;
                    if (prog != null && expectOut > 0) prog.bytes(out.size(), expectOut);
                }
                if (got) last = System.currentTimeMillis();
                if (ch.isClosed()) {
                    if (in.available() > 0) continue;
                    break;
                }
                if (!session.isConnected()) throw new Disconnected("명령 도중 연결이 끊겼습니다.", null);
                if (System.currentTimeMillis() - last > idleTimeoutMs) throw new IOException("시간 초과: " + shortCmd(cmd));
                try { Thread.sleep(got ? 1 : 20); } catch (InterruptedException e) { throw new IOException("중단됨", e); }
            }
            return new Result(ch.getExitStatus(), out.toByteArray(), err.toString("ISO-8859-1").trim());
        } catch (JSchException e) {
            if (!session.isConnected()) throw new Disconnected("연결이 끊겼습니다: " + e.getMessage(), e);
            throw new IOException("통신 오류: " + e.getMessage(), e);
        } catch (IOException e) {
            if (e instanceof Disconnected) throw e;
            if (!session.isConnected()) throw new Disconnected("연결이 끊겼습니다: " + e.getMessage(), e);
            throw e;
        } finally {
            if (ch != null) ch.disconnect();
        }
    }
    }

    /** 파일 전체를 cat 으로 받는다. 크기가 맞지 않으면 실패. */
    public byte[] download(String path, long expectSize, Progress prog) throws IOException {
        Result r = exec("cat " + q(path), null, prog, expectSize, 30000);
        if (!r.ok()) throw new IOException("파일 읽기 실패: " + path + " (" + r.err + ")");
        if (expectSize > 0 && r.out.length != expectSize)
            throw new IOException(String.format("전송 크기 불일치: %s 받은 %,d / 예상 %,d 바이트", path, r.out.length, expectSize));
        return r.out;
    }

    /** 휴대폰의 데이터를 cat > path 로 보낸다. */
    public void upload(String path, byte[] data, Progress prog) throws IOException {
        Result r = exec("cat > " + q(path), data, prog, 0, 30000);
        if (!r.ok()) throw new IOException("파일 쓰기 실패: " + path + " (" + r.err + ")");
    }

    /** ls -l 의 크기. 파일이 없으면 -1. */
    public long size(String path) throws IOException {
        Result r = exec("ls -l " + q(path) + " 2>/dev/null");
        if (!r.ok()) return -1;
        String[] f = r.text().split("\\s+");
        if (f.length >= 5) {
            try { return Long.parseLong(f[4]); } catch (NumberFormatException ignored) {}
        }
        for (String t : f) if (t.matches("\\d{4,}")) return Long.parseLong(t);
        throw new IOException("파일 크기를 읽을 수 없습니다: " + r.text());
    }

    public boolean exists(String path) throws IOException {
        return exec("ls " + q(path) + " >/dev/null 2>&1").ok();
    }

    /** dd + sed -n l 로 4바이트 블록 단위 구간을 읽는다 (헤드유닛에 od/hexdump 가 없다). */
    public byte[] readBlocks(String path, int skipBlocks, int count) throws IOException {
        Result r = exec("dd if=" + q(path) + " bs=4 skip=" + skipBlocks + " count=" + count + " 2>/dev/null | sed -n l");
        byte[] b = Patch.parseSedL(Patch.latin1(r.out), count * 4);
        if (b == null) throw new IOException("바이트를 읽을 수 없습니다: " + r.text());
        return b;
    }

    static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private static String shortCmd(String c) { return c.length() > 60 ? c.substring(0, 60) + "…" : c; }

    private static final class PwInfo implements UserInfo, UIKeyboardInteractive {
        private final String pw;
        PwInfo(String pw) { this.pw = pw; }
        public String getPassphrase() { return null; }
        public String getPassword() { return pw; }
        public boolean promptPassword(String m) { return true; }
        public boolean promptPassphrase(String m) { return false; }
        public boolean promptYesNo(String m) { return true; }
        public void showMessage(String m) {}
        public String[] promptKeyboardInteractive(String d, String n, String i, String[] prompt, boolean[] echo) {
            String[] r = new String[prompt.length];
            for (int k = 0; k < r.length; k++) r[k] = pw;
            return r;
        }
    }
}
