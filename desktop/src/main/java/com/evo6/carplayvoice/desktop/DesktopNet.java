package com.evo6.carplayvoice.desktop;

import com.evo6.carplayvoice.core.Patch;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 데스크톱용 네트워크 유틸. PC는 어댑터 바인딩이 필요 없어 일반 소켓만 쓴다. */
final class DesktopNet {
    private DesktopNet() {}

    static final int BMW_DIAG_PORT = 6801;
    static final String HU_LINK_LOCAL_PREFIX = "169.254.199.";
    static final int MODE_WIRED = 0, MODE_WIRELESS = 1;

    /** 인터페이스 이름/설명으로 무선 여부를 추정한다(Windows: "Wi-Fi", 리눅스: wlan 등). */
    static boolean isWireless(NetworkInterface ni) {
        String s;
        try { s = (ni.getName() + " " + ni.getDisplayName()).toLowerCase(); }
        catch (Exception e) { s = ni.getName().toLowerCase(); }
        return s.contains("wi-fi") || s.contains("wifi") || s.contains("wlan")
                || s.contains("wireless") || s.contains("802.11");
    }

    /** 선택한 모드(유선/무선) 인터페이스의 IPv4 주소들. 해당 종류가 없으면 전체로 폴백. */
    static List<String> localIPv4(int mode) {
        List<String> match = new ArrayList<>(), all = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                boolean wl = isWireless(ni);
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    all.add(ip);
                    if ((mode == MODE_WIRELESS) == wl) match.add(ip);
                }
            }
        } catch (Exception ignored) {}
        return match.isEmpty() ? all : match;
    }

    /** 모드별 검색 대역: 주어진 주소들의 /24 + (유선일 때) 링크로컬 + 사용자가 넣은 대역. */
    static List<String> prefixes(int mode, List<String> ownIpsForMode, String extra) {
        Set<String> s = new LinkedHashSet<>();
        for (String ip : ownIpsForMode) { String p = normalizePrefix(ip); if (p != null) s.add(p); }
        if (mode == MODE_WIRED) s.add(HU_LINK_LOCAL_PREFIX);
        if (extra != null) for (String e : extra.split("[,\\s]+")) { String p = normalizePrefix(e); if (p != null) s.add(p); }
        return new ArrayList<>(s);
    }

    static final class Host {
        final String banner;
        final boolean bmwDiag;
        Host(String b, boolean d) { banner = b; bmwDiag = d; }
    }

    interface ScanProgress { void done(int n, int total); }

    static Socket open(String host, int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        return s;
    }

    /** JSch가 쓸 소켓 팩토리 (일반 소켓). */
    static com.jcraft.jsch.SocketFactory jsch(final int timeoutMs) {
        return new com.jcraft.jsch.SocketFactory() {
            @Override public Socket createSocket(String host, int port) throws IOException { return open(host, port, timeoutMs); }
            @Override public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            @Override public java.io.OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        };
    }

    /** 이 PC가 가진 IPv4 주소들. */
    static List<String> localIPv4() {
        List<String> r = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address) r.add(a.getHostAddress());
            }
        } catch (Exception ignored) {}
        return r;
    }

    static String normalizePrefix(String p) {
        p = p.trim();
        if (p.isEmpty()) return null;
        int slash = p.indexOf('/');
        if (slash >= 0) p = p.substring(0, slash);
        String[] parts = p.split("\\.");
        if (parts.length < 3) return null;
        for (int i = 0; i < 3; i++) {
            try { int v = Integer.parseInt(parts[i]); if (v < 0 || v > 255) return null; }
            catch (NumberFormatException e) { return null; }
        }
        return parts[0] + "." + parts[1] + "." + parts[2] + ".";
    }

    static List<String> prefixes(List<String> ownIps, String extra) {
        Set<String> s = new LinkedHashSet<>();
        for (String ip : ownIps) { String p = normalizePrefix(ip); if (p != null) s.add(p); }
        s.add(HU_LINK_LOCAL_PREFIX);
        if (extra != null) for (String e : extra.split("[,\\s]+")) { String p = normalizePrefix(e); if (p != null) s.add(p); }
        return new ArrayList<>(s);
    }

    static String banner(Socket s, int timeoutMs) {
        try {
            s.setSoTimeout(timeoutMs);
            InputStream in = s.getInputStream();
            StringBuilder b = new StringBuilder();
            int c;
            while (b.length() < 200 && (c = in.read()) >= 0) {
                if (c == '\n') break;
                if (c >= 0x20 && c < 0x7f) b.append((char) c);
            }
            return b.toString().trim();
        } catch (IOException e) { return ""; }
    }

    static boolean looksLikeOtherDevice(String banner) {
        String b = banner.toLowerCase();
        return b.contains("ubuntu") || b.contains("debian") || b.contains("raspbian") || b.contains("synology")
                || b.contains("windows") || b.contains("freebsd") || b.contains("openwrt");
    }

    static LinkedHashMap<String, Host> scan(List<String> prefixes, List<String> exclude, final int port,
                                            final int timeoutMs, final ScanProgress prog) throws InterruptedException {
        final List<String> hosts = new ArrayList<>();
        for (String p : prefixes) for (int i = 1; i <= 254; i++) {
            String h = p + i;
            if (!exclude.contains(h)) hosts.add(h);
        }
        final Map<String, Host> open = new ConcurrentHashMap<>();
        final AtomicInteger done = new AtomicInteger();
        ExecutorService ex = Executors.newFixedThreadPool(48);
        for (final String h : hosts) {
            ex.execute(() -> {
                String b = null;
                try (Socket s = open(h, port, timeoutMs)) { b = banner(s, Math.max(1500, timeoutMs * 2)); }
                catch (IOException ignored) {}
                if (b != null) {
                    boolean diag = false;
                    try (Socket d6 = open(h, BMW_DIAG_PORT, timeoutMs)) { diag = true; } catch (IOException ignored) {}
                    open.put(h, new Host(b, diag));
                }
                int d = done.incrementAndGet();
                if (prog != null && (d % 32 == 0 || d == hosts.size())) prog.done(d, hosts.size());
            });
        }
        ex.shutdown();
        if (!ex.awaitTermination(5, TimeUnit.MINUTES)) ex.shutdownNow();
        List<String> keys = new ArrayList<>(open.keySet());
        Collections.sort(keys, (a, b) -> {
            boolean la = a.startsWith(HU_LINK_LOCAL_PREFIX), lb = b.startsWith(HU_LINK_LOCAL_PREFIX);
            if (la != lb) return la ? -1 : 1;
            long ka = ipKey(a), kb = ipKey(b);
            return Long.compare(ka, kb);
        });
        LinkedHashMap<String, Host> r = new LinkedHashMap<>();
        for (String k : keys) r.put(k, open.get(k));
        return r;
    }

    private static long ipKey(String ip) {
        long v = 0;
        for (String p : ip.split("\\.")) {
            try { v = v * 256 + Integer.parseInt(p); } catch (NumberFormatException e) { v = v * 256; }
        }
        return v;
    }

    /** 진단 채널(HSFZ 6801)로 ECU 리셋을 보낸다. */
    static com.evo6.carplayvoice.core.DiagReset.Verdict ecuReset(String ip, int sub, int timeoutMs) throws IOException {
        try (Socket s = open(ip, com.evo6.carplayvoice.core.DiagReset.PORT, timeoutMs)) {
            s.setSoTimeout(timeoutMs);
            s.getOutputStream().write(com.evo6.carplayvoice.core.DiagReset.ecuResetFrame(sub));
            s.getOutputStream().flush();
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[256];
            long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 4000) {
                int r;
                try { r = s.getInputStream().read(buf); } catch (java.net.SocketTimeoutException e) { break; }
                if (r < 0) break;
                b.write(buf, 0, r);
                if (b.size() >= 6 && com.evo6.carplayvoice.core.DiagReset.interpret(b.toByteArray()) != com.evo6.carplayvoice.core.DiagReset.Verdict.UNKNOWN) break;
            }
            return com.evo6.carplayvoice.core.DiagReset.interpret(b.toByteArray());
        }
    }
}
