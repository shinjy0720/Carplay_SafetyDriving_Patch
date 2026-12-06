package com.evo6.carplayvoice;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 연결 방식(유선 이더넷 / Wi-Fi OBD / 기본 네트워크)별 네트워크 선택과 SSH 호스트 검색. */
final class NetTools {
    private NetTools() {}

    static final int MODE_ETHERNET = 0;
    static final int MODE_WIFI = 1;
    static final int MODE_DEFAULT = 2;

    /** 헤드유닛이 흔히 쓰는 링크로컬 대역. */
    static final String HU_LINK_LOCAL_PREFIX = "169.254.199.";

    interface ScanProgress { void done(int n, int total); }

    /**
     * 선택한 방식의 네트워크. 기본 네트워크 모드면 null(시스템 라우팅을 따름).
     * Wi-Fi OBD 어댑터는 인터넷이 없어서 휴대폰이 모바일 데이터로 우회하려 하므로,
     * 소켓을 이 네트워크에 직접 묶어야 어댑터로 나간다.
     */
    static Network find(Context c, int mode) {
        if (mode == MODE_DEFAULT) return null;
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        int t = mode == MODE_ETHERNET ? NetworkCapabilities.TRANSPORT_ETHERNET : NetworkCapabilities.TRANSPORT_WIFI;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null && nc.hasTransport(t)) return n;
        }
        return null;
    }

    /**
     * USB-이더넷 어댑터에서 올라온 링크로컬(169.254.x) IPv4 주소들.
     * 일부 폰은 USB-이더넷을 ConnectivityManager 에 TRANSPORT_ETHERNET 네트워크로 등록하지 않지만
     * (그래서 find() 가 null), java.net 인터페이스로는 169.254 주소가 보인다. 이게 하나라도 있으면
     * 어댑터·케이블·차가 살아있다는 뜻 — Network 객체 없이 기본(커널) 라우팅으로 169.254 대역에 바로 닿는다
     * (링크로컬은 그 인터페이스로 라우팅됨 — 바바리안 SSH 등이 되는 이유).
     */
    static List<String> wiredLinkLocalIps() {
        List<String> r = new ArrayList<>();
        try {
            for (java.net.NetworkInterface ni : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (ni.isLoopback() || !ni.isUp()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(java.util.Locale.ROOT);
                if (nm.startsWith("wlan") || nm.startsWith("rmnet") || nm.startsWith("ccmni")
                        || nm.startsWith("p2p") || nm.startsWith("tun") || nm.startsWith("dummy")) continue; // Wi-Fi/모바일/VPN 제외
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    java.net.InetAddress a = ia.getAddress();
                    if (a instanceof Inet4Address) {
                        String ip = a.getHostAddress();
                        // 링크로컬(169.254)뿐 아니라 어댑터가 차 게이트웨이에서 받은 실주소(192.168.x/10.x/172.x)도 수집.
                        // 일부 차는 ENET 이 169.254 가 아니라 192.168.x DHCP 를 줘서, 그 대역을 스캔해야 HU 를 찾는다.
                        if (ip != null && !r.contains(ip)) r.add(ip);
                    }
                }
            }
        } catch (Exception ignored) {}
        return r;
    }

    /** 휴대폰이 그 네트워크에서 받은 IPv4 주소들. */
    static List<String> ipv4(Context c, Network n) {
        List<String> r = new ArrayList<>();
        if (n == null) return r;
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp == null) return r;
        for (LinkAddress la : lp.getLinkAddresses()) {
            if (la.getAddress() instanceof Inet4Address) r.add(la.getAddress().getHostAddress());
        }
        return r;
    }

    static Socket open(Network n, String host, int port, int timeoutMs) throws IOException {
        Socket s = n != null ? n.getSocketFactory().createSocket() : new Socket();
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

    static com.jcraft.jsch.SocketFactory jsch(final Network n, final int timeoutMs) {
        return new com.jcraft.jsch.SocketFactory() {
            @Override public Socket createSocket(String host, int port) throws IOException { return open(n, host, port, timeoutMs); }
            @Override public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            @Override public OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        };
    }

    /** "192.168.16", "192.168.16.", "192.168.16.0/24" → "192.168.16." */
    static String normalizePrefix(String p) {
        p = p.trim();
        if (p.isEmpty()) return null;
        int slash = p.indexOf('/');
        if (slash >= 0) p = p.substring(0, slash);
        String[] parts = p.split("\\.");
        if (parts.length < 3) return null;
        for (int i = 0; i < 3; i++) {
            try {
                int v = Integer.parseInt(parts[i]);
                if (v < 0 || v > 255) return null;
            } catch (NumberFormatException e) { return null; }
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

    /** SSH 서버가 접속 직후 보내는 식별 문자열(예: SSH-2.0-OpenSSH_8.4). 못 읽으면 빈 문자열. */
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
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * 각 대역 .1~.254 의 port 를 동시에 두드려 열린 호스트와 그 SSH 식별 문자열을 찾는다.
     * 헤드유닛 대역(169.254.199.x)을 앞에 둔다.
     */
    /** BMW 진단 포트(HSFZ). 차량(게이트웨이)이 응답한다. */
    static final int BMW_DIAG_PORT = 6801;

    /** 검색 결과: SSH 식별 문자열과 같은 주소의 BMW 진단 포트 응답 여부. */
    static final class Host {
        final String banner;
        final boolean bmwDiag;
        Host(String b, boolean d) { banner = b; bmwDiag = d; }
    }

    static LinkedHashMap<String, Host> scan(final Network n, List<String> prefixes, List<String> exclude, final int port,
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
                try (Socket s = open(n, h, port, timeoutMs)) {
                    b = banner(s, Math.max(1500, timeoutMs * 2));
                } catch (IOException ignored) {}
                if (b != null) {
                    boolean diag = false;
                    try (Socket d6 = open(n, h, BMW_DIAG_PORT, timeoutMs)) { diag = true; } catch (IOException ignored) {}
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
            return ipKey(a) - ipKey(b) < 0 ? -1 : (ipKey(a) == ipKey(b) ? 0 : 1);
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

    /** 일반 PC·NAS·공유기에서 흔히 보이는 식별 문자열이면 true (헤드유닛일 가능성이 낮음). */
    static boolean looksLikeOtherDevice(String banner) {
        String b = banner.toLowerCase(java.util.Locale.ROOT);
        return b.contains("ubuntu") || b.contains("debian") || b.contains("raspbian") || b.contains("synology")
                || b.contains("windows") || b.contains("freebsd") || b.contains("openwrt");
    }
}
