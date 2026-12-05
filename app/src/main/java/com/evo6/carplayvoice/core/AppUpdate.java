package com.evo6.carplayvoice.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 앱 자체 업데이트 (안드로이드·PC 공용). GitHub 공개 릴리스를 로그인 없이 읽는다.
 *  - 안드로이드: app-android-v2.0.P-N 릴리스의 .apk (예전 v1.0.N 도 호환)
 *  - PC:        app-pc-v2.0.P-N 릴리스의 …win64….zip
 * 버전 비교는 태그 끝의 빌드 번호 N(안드로이드 versionCode, PC app.build).
 * 받은 파일은 GitHub 가 기록한 sha256(없으면 릴리스의 SHA256SUMS*.txt)으로 검증한다.
 */
public final class AppUpdate {

    public static final String OWNER = "shinjy0720", REPO = "Carplay_SafetyDriving_Patch";
    public static final String ANDROID_PREFIX = "app-android-v", PC_PREFIX = "app-pc-v";

    public interface Log { void line(String s); }

    /** 새 버전 정보. */
    public static final class Info {
        public final String tag, fileName, url, sumsUrl;
        public final String sha256;   // GitHub digest (없으면 null → SHA256SUMS 로)
        public final int build;
        Info(String tag, int build, String fileName, String url, String sha256, String sumsUrl) {
            this.tag = tag; this.build = build; this.fileName = fileName; this.url = url; this.sha256 = sha256; this.sumsUrl = sumsUrl;
        }
        /** 표시 버전: 태그 app-android-v2.0.3-41 → "2.0.3", 예전 app-android-v1.0.38 → "1.0.38". */
        public String version() {
            String t = tag == null ? "" : tag;
            int v = t.lastIndexOf('v');
            String s = v >= 0 ? t.substring(v + 1) : t;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+\\.\\d+\\.\\d+)-\\d+").matcher(s);
            return m.matches() ? m.group(1) : s;
        }
    }

    /**
     * tagPrefix 릴리스 중 빌드 번호가 가장 큰 정식 릴리스를 찾아, current 보다 크고 원하는 파일이 있으면 돌려준다(없으면 null).
     */
    public static Info check(String tagPrefix, int current, String fileSuffix, String fileContains) throws IOException {
        String json = new String(get("https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases?per_page=100", null), "UTF-8");
        return checkJson(json, tagPrefix, current, fileSuffix, fileContains);
    }

    /** 릴리스 목록 JSON 에서 고른다(check 의 본체 — 네트워크 없이 시험할 수 있게 분리). */
    static Info checkJson(String json, String tagPrefix, int current, String fileSuffix, String fileContains) {
        Info best = null;
        for (String seg : releases(json)) {
            String tag = firstString(seg, "tag_name");
            if (tag == null || !tag.startsWith(tagPrefix) || firstBool(seg, "prerelease") || firstBool(seg, "draft")) continue;
            int b = buildOf(tag);
            if (b <= 0 || (best != null && b <= best.build)) continue;
            String pickName = null, pickUrl = null, pickSha = null, sums = null;
            String key = "\"browser_download_url\"";
            int prev = 0, i;
            while ((i = seg.indexOf(key, prev)) >= 0) {
                String url = firstString(seg.substring(i), "browser_download_url");
                if (url == null) break;
                String region = seg.substring(prev, i);
                String digest = lastString(region, "digest");
                String name = url.substring(url.lastIndexOf('/') + 1);
                try { name = java.net.URLDecoder.decode(name, "UTF-8"); } catch (Exception ignored) {}
                String n = name.toLowerCase();
                if (n.startsWith("sha256sums") && n.endsWith(".txt")) sums = url;
                else if (n.endsWith(fileSuffix) && (fileContains == null || n.contains(fileContains))) {
                    pickName = name; pickUrl = url;
                    pickSha = digest != null && digest.startsWith("sha256:") ? digest.substring(7).toLowerCase() : null;
                }
                prev = i + key.length();
            }
            if (pickUrl != null) best = new Info(tag, b, pickName, pickUrl, pickSha, sums);
        }
        return best == null || best.build <= current ? null : best;
    }

    /** 파일을 받아 검증한다. 해시가 맞지 않으면 예외. */
    public static byte[] download(Info i, Log log) throws IOException {
        if (log != null) log.line("다운로드: " + i.fileName);
        byte[] data = get(i.url, log);
        String want = i.sha256;
        if (want == null && i.sumsUrl != null) {
            String sums = new String(get(i.sumsUrl, null), "UTF-8");
            for (String line : sums.split("\\r?\\n")) {
                String[] p = line.trim().split("\\s+\\*?", 2);
                if (p.length == 2 && p[1].trim().equals(i.fileName) && p[0].matches("[0-9a-fA-F]{64}")) want = p[0].toLowerCase();
            }
        }
        String got = sha256(data);
        if (want == null) throw new IOException("검증용 해시를 찾지 못해 설치하지 않습니다: " + i.fileName);
        if (!want.equals(got)) throw new IOException("받은 파일이 손상됐거나 변조됐습니다(SHA-256 불일치). 다시 시도하세요.");
        if (log != null) log.line(String.format("받기 완료 %,d 바이트, SHA-256 검증 완료", data.length));
        return data;
    }

    /** 태그/버전 문자열의 마지막 숫자(app-android-v1.0.57 → 57). 없으면 -1. */
    public static int buildOf(String v) {
        if (v == null) return -1;
        int i = v.length();
        while (i > 0 && Character.isDigit(v.charAt(i - 1))) i--;
        if (i == v.length()) return -1;
        try { return Integer.parseInt(v.substring(i)); } catch (NumberFormatException e) { return -1; }
    }

    /** zip 을 destDir 에 푼다(폴더 밖으로 나가는 경로는 거부). */
    public static void unzip(byte[] zip, File destDir) throws IOException {
        if (!destDir.exists() && !destDir.mkdirs()) throw new IOException("폴더를 만들 수 없습니다: " + destDir);
        String root = destDir.getCanonicalPath() + File.separator;
        try (ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = zin.getNextEntry()) != null) {
                File out = new File(destDir, e.getName());
                if (!out.getCanonicalPath().startsWith(root)) throw new IOException("안전하지 않은 zip 경로: " + e.getName());
                if (e.isDirectory()) { out.mkdirs(); continue; }
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int c;
                    while ((c = zin.read(buf)) > 0) os.write(buf, 0, c);
                }
            }
        }
    }

    // ------------------------------------------------------------------ HTTP / JSON (작게)

    /** GET. github.com → objects.githubusercontent.com 처럼 다른 호스트로 가는 리다이렉트도 따라간다. */
    static byte[] get(String url, Log log) throws IOException {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "MINI-CarPlay-SafeDrive-Patch");
            c.setRequestProperty("Accept", u.contains("api.github.com") ? "application/vnd.github+json" : "application/octet-stream");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("리다이렉트 주소 없음: " + u);
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code + " (" + (code == 403 ? "잠시 후 다시 시도하세요" : u) + ")");
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                return b.toByteArray();
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("리다이렉트가 너무 많습니다: " + url);
    }

    static String sha256(byte[] d) throws IOException {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(d);
            StringBuilder sb = new StringBuilder();
            for (byte x : h) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /** 릴리스 배열을 "tag_name" 위치로 잘라 릴리스별 조각으로. */
    static List<String> releases(String json) {
        List<String> out = new ArrayList<>();
        List<Integer> st = new ArrayList<>();
        String k = "\"tag_name\"";
        int i = 0;
        while ((i = json.indexOf(k, i)) >= 0) { st.add(i); i += k.length(); }
        for (int x = 0; x < st.size(); x++) out.add(json.substring(st.get(x), x + 1 < st.size() ? st.get(x + 1) : json.length()));
        return out;
    }

    static String firstString(String json, String key) {
        List<String> all = strings(json, key, true);
        return all.isEmpty() ? null : all.get(0);
    }

    static String lastString(String json, String key) {
        List<String> all = strings(json, key, false);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    static boolean firstBool(String json, String key) {
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return false;
        int j = i + needle.length();
        while (j < json.length() && (json.charAt(j) == ' ' || json.charAt(j) == ':' || json.charAt(j) == '\t')) j++;
        return json.startsWith("true", j);
    }

    private static List<String> strings(String json, String key, boolean firstOnly) {
        List<String> out = new ArrayList<>();
        String needle = "\"" + key + "\"";
        int i = 0;
        while ((i = json.indexOf(needle, i)) >= 0) {
            int j = i + needle.length();
            while (j < json.length() && (json.charAt(j) == ' ' || json.charAt(j) == ':' || json.charAt(j) == '\t')) j++;
            if (j < json.length() && json.charAt(j) == '"') {
                StringBuilder sb = new StringBuilder();
                for (int p = j + 1; p < json.length(); p++) {
                    char ch = json.charAt(p);
                    if (ch == '\\' && p + 1 < json.length()) {
                        char nx = json.charAt(++p);
                        if (nx == 'u' && p + 4 < json.length()) { sb.append((char) Integer.parseInt(json.substring(p + 1, p + 5), 16)); p += 4; }
                        else sb.append(nx == 'n' ? '\n' : nx == 't' ? '\t' : nx);
                    } else if (ch == '"') break;
                    else sb.append(ch);
                }
                out.add(sb.toString());
                if (firstOnly) return out;
            }
            i = j;
        }
        return out;
    }

    private AppUpdate() {}
}
