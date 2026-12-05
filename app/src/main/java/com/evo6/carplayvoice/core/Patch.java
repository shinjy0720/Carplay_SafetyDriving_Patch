package com.evo6.carplayvoice.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 패치 대상 상수, 파일 분석, sed -n l 출력 해석.
 * Android 의존성이 없어서 PC에서도 컴파일·테스트할 수 있다.
 *
 * 패치 방법 원문: PirouetteFlip, "BMW EVO ID6: Restoring CarPlay Voice Guidance Without a Destination"
 * https://github.com/PirouetteFlip/bmw-evo-id6-carplay-no-destination-voice (CC BY-NC-SA 4.0)
 */
public final class Patch {
    private Patch() {}

    public static final String LIVE = "/opt/conn/bin/Connectivity";
    public static final String ORIG = "/opt/conn/bin/Connectivity.orig";
    public static final String NEW = "/opt/conn/bin/Connectivity.new";
    public static final String RST = "/opt/conn/bin/Connectivity.rst";
    public static final String MOUNT_DEV = "/fs/sda0";
    public static final String USB_DIR = "/fs/usb0";
    public static final String USB_BACKUP = "/fs/usb0/t_Connectivity.orig";
    public static final String SHM_NOP = "/dev/shmem/t_nop";
    public static final String SHM_PATCHED = "/dev/shmem/t_Conn_patched";
    public static final String SHM_RESTORE = "/dev/shmem/t_restore";
    public static final String SHM_RC = "/dev/shmem/t_swap_rc";

    /** 원문에서 검증된 원본 (BMW F33 LCI, 7,529,956 바이트). */
    public static final String KNOWN_SHA256 = "17a31d3cabfb4d1d3ae535d85d4e1999ef999d57de3face258401d4396641d5f";
    public static final long KNOWN_SIZE = 7529956L;
    public static final int KNOWN_BEQ_OFFSET = 0x4FC44C;

    public static final byte[] BEQ = hex("1900000a");
    public static final byte[] NOP = hex("0000a0e1");
    public static final int BEQ_INDEX = 12;

    /** 펌웨어별 서명(beq 앞뒤 20바이트). 새 펌웨어 패턴이 모이면 여기에 한 줄씩 추가한다. */
    public static final class Signature {
        public final String name;
        public final byte[] orig;     // 원본 패턴(beq 앞뒤)
        public final byte[] patched;  // 같은 구간, beq가 NOP으로 바뀐 패턴
        public final int beqIndex;    // 구간 내 beq 위치
        public final String verifiedSha;    // 이 서명으로 확인된 원본 파일의 SHA-256(없으면 null)
        public final int verifiedBeqOffset; // 그 파일에서의 beq 파일 오프셋
        public final String verifiedPatchedSha; // 그 원본을 패치한 파일의 SHA-256(없으면 null)
        public final long expectedSize;     // 이 서명이 적용되는 펌웨어 크기(0 = 지정 안 함)
        Signature(String name, String origHex, int beqIndex) {
            this(name, origHex, beqIndex, null, -1, null, 0);
        }
        Signature(String name, String origHex, int beqIndex, String verifiedSha, int verifiedBeqOffset) {
            this(name, origHex, beqIndex, verifiedSha, verifiedBeqOffset, null, 0);
        }
        Signature(String name, String origHex, int beqIndex, String verifiedSha, int verifiedBeqOffset, String verifiedPatchedSha) {
            this(name, origHex, beqIndex, verifiedSha, verifiedBeqOffset, verifiedPatchedSha, 0);
        }
        Signature(String name, String origHex, int beqIndex, String verifiedSha, int verifiedBeqOffset, String verifiedPatchedSha, long expectedSize) {
            this.name = name;
            this.orig = hex(origHex);
            this.beqIndex = beqIndex;
            this.patched = orig.clone();
            System.arraycopy(NOP, 0, this.patched, beqIndex, 4);
            this.verifiedSha = verifiedSha;
            this.verifiedBeqOffset = verifiedBeqOffset;
            this.verifiedPatchedSha = verifiedPatchedSha;
            this.expectedSize = expectedSize;
        }
        /** 자동 탐지용: 파일에서 떼어온 24바이트 구간으로 서명을 만든다(beq 위치는 BEQ 로 강제). */
        Signature(String name, byte[] region24, int beqIndex) {
            this.name = name;
            this.orig = region24.clone();
            System.arraycopy(BEQ, 0, this.orig, beqIndex, 4);
            this.beqIndex = beqIndex;
            this.patched = this.orig.clone();
            System.arraycopy(NOP, 0, this.patched, beqIndex, 4);
            this.verifiedSha = null;
            this.verifiedBeqOffset = -1;
            this.verifiedPatchedSha = null;
            this.expectedSize = 0;
        }
    }

    /** 알려진 서명 목록. 다른 펌웨어의 패턴을 확인하면 여기에 한 줄씩 추가만 하면 된다. */
    public static final Signature[] SIGNATURES = {
        new Signature("EVO ID6 (F33 LCI 계열)", "2c3093e5 33ff2fe1 000050e3 1900000a 243094e5", 12,
                null, -1, null, 7529956L),
        // 7,520,740바이트 빌드: 진짜 지점은 handleAltAudioUpdate 의 beq(0x4FB988, trace 문자열 ref 0x4FB8B4).
        // 같은 beq 바이트가 다른 함수(0x5044C8)에도 있는데, 그쪽 6번째 명령은 0310a0e3, 진짜 지점은 1a2300e3 라 구분된다.
        // 2026-12-05 정정: 이전 등록은 원본/패치를 거꾸로 + 지점도 0x5044C8(엉뚱한 함수)이었다.
        //   원본 0d5defff… 를 0x4FB988 에서 패치하면 f2c825… 가 된다(= 이전의 잘못된 "원본").
        //   이전의 "패치본" f28f806f 는 거기에 0x5044C8 까지 또 NOP 한 이중 오패치였음.
        new Signature("EVO ID6 (7,520,740바이트 계열)", "243093e5 33ff2fe1 000050e3 1900000a 243094e5 1a2300e3", 12,
                "0d5defff496134f557ee98a780e2bc019bf735fbd29e67f2c2e195bbfb862374", 0x4FB988,
                "f2c8259354f6de990e818a2601088bda46a8d83f4adaea037b4ac685b509de3d", 7520740L),
        // 7,529,836바이트 빌드: 패치 지점은 F33 과 같은 handleAltAudioUpdate 의 beq(0x4FC44C).
        // 같은 beq 바이트가 다른 함수(SSBC DSnk, 0x1C7E8C)에도 있어서, 뒤의 movw r2,#794(1a2300e3)까지 24바이트로 집는다.
        // (이전 판은 0x1C7E8C 를 집었는데, 그건 안내음 경로와 무관한 오디오 싱크 코드였다 → WRONG_PATCH 로 감지)
        // 2026-12-05 원본(SHA e05c11b7…) 확인: 0x4FC3A8 의 함수가 trace "[CDipoConDipoConnectionMasterClient: %d] handleAltAudioUpdate:
        // bDuckAudio …" 를 쓰는 handleAltAudioUpdate 이고, 0x4FC44C 의 beq 는 그 안의 두 번째 vtable 호출(+0x2C) 결과 검사 — 원문과 같은 지점.
        new Signature("EVO ID6 (7,529,836바이트 계열)", "2c3093e5 33ff2fe1 000050e3 1900000a 243094e5 1a2300e3", 12,
                "e05c11b74064bd09b72b7992330e9512e0cc1a659357df3473b92dea73c8de0f", 0x4FC44C,
                "28d532c156cbf8349f5f7fab33433ffb8611a1f43fcaffbc0058150757611316", 7529836L),
        // 7,529,164바이트 빌드: 자동 탐지로 handleAltAudioUpdate 의 beq(0x4FC22C) 확인. 2026-12-05 원본 등록.
        new Signature("EVO ID6 (7,529,164바이트 계열)", "2c3093e5 33ff2fe1 000050e3 1900000a 243094e5 1a2300e3", 12,
                "696f3c416b244b6ebd1a296400b37ccb8e9ba2c9022269b36980dafe0b279f8b", 0x4FC22C,
                "7623523aa2338a10aca3bf4d1deec0295bb9821132e65c56c0ad7ed302235c20", 7529164L),
    };

    /** 이전 판이 잘못 패치한 지점(크기별). 이 패턴(NOP)이 있으면 원본 복원 후 다시 패치해야 한다. */
    public static final class WrongPatch {
        public final long size; public final byte[] pattern; public final int beqIndex;
        WrongPatch(long size, String patchedHex, int beqIndex) { this.size = size; this.pattern = hex(patchedHex); this.beqIndex = beqIndex; }
    }
    public static final WrongPatch[] WRONG_PATCHES = {
        new WrongPatch(7529836L, "583093e5 33ff2fe1 000050e3 0000a0e1 243094e5 0500a0e1", 12),  // 0x1C7E8C (SSBC DSnk)
        new WrongPatch(7520740L, "243093e5 33ff2fe1 000050e3 0000a0e1 243094e5 0310a0e3", 12),  // 0x5044C8 (엉뚱한 함수, 이전 오패치)
    };

    /** 하위호환: 기본 서명의 20바이트 패턴. */
    public static final byte[] PATTERN_ORIG = SIGNATURES[0].orig;
    public static final byte[] PATTERN_PATCHED = SIGNATURES[0].patched;

    public enum State { ORIGINAL, PATCHED, UNSUPPORTED, AMBIGUOUS, NOT_ELF, WRONG_PATCH }

    public static final class Analysis {
        public State state;
        public long size;
        public String sha256;
        /** 20바이트 구간 시작 오프셋 (state가 ORIGINAL/PATCHED일 때). */
        public int regionOffset = -1;
        /** 원문과 SHA-256까지 같은 원본인지. */
        public boolean knownOriginal;
        public int origHits, patchedHits;
        /** 잘못 패치된 지점의 beq 오프셋(WRONG_PATCH 일 때). */
        public int wrongOffset = -1;
        public boolean autoDetected = false;  // 서명표가 아니라 handleAltAudioUpdate 기준으로 자동 탐지했는가
        /** 매칭된 서명 (ORIGINAL/PATCHED일 때). */
        public Signature sig;

        int beqIdx() { return sig != null ? sig.beqIndex : BEQ_INDEX; }
        public int beqOffset() { return regionOffset + beqIdx(); }
        public int beqBlock() { return beqOffset() / 4; }
        public int regionBlock() { return regionOffset / 4; }
        public byte[] patternOrig() { return sig != null ? sig.orig : PATTERN_ORIG; }
        public byte[] patternPatched() { return sig != null ? sig.patched : PATTERN_PATCHED; }

        public String describe() {
            StringBuilder b = new StringBuilder();
            b.append(String.format("크기 %,d 바이트 · SHA-256 %s…\n", size, sha256.substring(0, 16)));
            switch (state) {
                case ORIGINAL:
                    b.append(String.format("원본 상태 (beq 19 00 00 0a) · 위치 0x%X (블록 %d)\n", beqOffset(), beqBlock()));
                    b.append(knownOriginal ? (KNOWN_SHA256.equals(sha256) ? "원문에서 검증된 원본과 SHA-256이 같습니다. 패치 가능합니다."
                                    : "검증된 원본(" + (sig != null ? sig.name : "?") + ")과 SHA-256이 같습니다. 패치 가능합니다.")
                            : autoDetected
                              ? "handleAltAudioUpdate 함수에서 패치 지점을 자동으로 찾았습니다. 패치할 수 있지만, 이 빌드 자체는 아직 실차 검증 전입니다."
                              : "원문과 SHA-256이 다른 펌웨어입니다. 서명 \"" + (sig != null ? sig.name : "?")
                                + "\"이(가) 한 곳에서만 발견되었지만 검증되지 않은 조합입니다.");
                    break;
                case PATCHED:
                    b.append(String.format("이미 패치된 차량입니다. (nop 00 00 a0 e1 · 위치 0x%X)\n", beqOffset()));
                    b.append("추가 패치는 필요 없습니다. 안내음이 안 나오면 재부팅만 해 주세요.");
                    break;
                case AMBIGUOUS:
                    b.append(String.format("패치 지점이 %d곳(원본 %d · 패치 %d)에서 발견되어 하나로 정할 수 없습니다. 지원하지 않습니다.",
                            origHits + patchedHits, origHits, patchedHits));
                    break;
                case WRONG_PATCH:
                    b.append(String.format("이전 버전 앱이 잘못된 위치(0x%X)를 패치한 파일입니다. 안내음이 나오지 않는 원인입니다.\n", wrongOffset));
                    b.append("'복원'에서 Connectivity.orig(원본)로 되돌린 뒤, 다시 진단 → 패치해 주세요. 재부팅은 해도 안전합니다.");
                    break;
                case NOT_ELF:
                    b.append("32비트 ARM ELF 실행 파일이 아닙니다. 파일을 잘못 받았을 수 있습니다.");
                    break;
                default:
                    b.append("패치 대상 패턴을 찾지 못했습니다. 이 펌웨어는 지원하지 않습니다(다른 서명이 필요할 수 있음).");
            }
            return b.toString();
        }
    }

    public static Analysis analyze(byte[] f) {
        Analysis a = new Analysis();
        a.size = f.length;
        a.sha256 = sha256(f);
        if (!isArmElf32(f)) { a.state = State.NOT_ELF; return a; }
        // 파일 SHA-256이 검증된 서명(원본 또는 패치본)과 같으면 그 서명만 쓴다. 다른(일반) 서명이
        // 이 펌웨어에서 우연히 orig/patched로 일치해(예: 자연 NOP) AMBIGUOUS가 되는 것을 막는다.
        for (WrongPatch w : WRONG_PATCHES) {
            if (w.size != a.size) continue;
            List<Integer> hits = findAll(f, w.pattern);
            if (!hits.isEmpty()) { a.state = State.WRONG_PATCH; a.wrongOffset = hits.get(0) + w.beqIndex; return a; }
        }
        // --- handleAltAudioUpdate 기준 자동 탐지(기본 경로) ---
        // 서명표에 없는 새 빌드라도, 로그 문자열 "handleAltAudioUpdate" 를 참조하는 함수 안의 beq 를 직접 찾아 패치 지점을 정한다.
        // (엉뚱한 함수에 같은 beq 바이트가 있어도 그쪽은 이 문자열을 참조하지 않으므로 걸리지 않는다.)
        int autoOff = autoLocateBeq(f);
        if (autoOff >= 12 && autoOff + 4 <= f.length && autoOff % 4 == 0) {
            byte[] cur = new byte[]{f[autoOff], f[autoOff + 1], f[autoOff + 2], f[autoOff + 3]};
            boolean isBeq = java.util.Arrays.equals(cur, BEQ), isNop = java.util.Arrays.equals(cur, NOP);
            if (isBeq || isNop) {
                byte[] region = new byte[24];
                System.arraycopy(f, autoOff - 12, region, 0, 24);
                a.autoDetected = true;
                a.regionOffset = autoOff - 12;
                a.sig = new Signature("자동 탐지(handleAltAudioUpdate)", region, 12);
                if (isBeq) {
                    a.state = State.ORIGINAL;
                    a.origHits = 1;
                    a.knownOriginal = (KNOWN_SHA256.equals(a.sha256) && autoOff == KNOWN_BEQ_OFFSET);
                    if (!a.knownOriginal) {
                        for (Signature vs : SIGNATURES) {
                            if (vs.verifiedSha != null && vs.verifiedSha.equals(a.sha256) && autoOff == vs.verifiedBeqOffset) {
                                a.knownOriginal = true; a.sig = vs; break;
                            }
                        }
                    }
                } else {
                    a.state = State.PATCHED;
                    a.patchedHits = 1;
                }
                return a;
            }
        }

        Signature[] pool = SIGNATURES;
        Signature verified = null;
        for (Signature s : SIGNATURES) {
            if ((s.verifiedSha != null && s.verifiedSha.equals(a.sha256))
                    || (s.verifiedPatchedSha != null && s.verifiedPatchedSha.equals(a.sha256))) {
                verified = s; break;
            }
        }
        if (verified != null) {
            pool = new Signature[]{verified};
        } else {
            // SHA가 안 맞으면(같은 계열의 다른 빌드 등) 파일 크기로 서명을 좁힌다. 크기가 일치하는 서명이
            // 있으면 그 서명들만 검사해, 다른 크기용 일반 서명이 우연히 끼어들어 AMBIGUOUS가 되는 것을 막는다.
            List<Signature> bySize = new ArrayList<>();
            for (Signature s : SIGNATURES) if (s.expectedSize == a.size) bySize.add(s);
            if (!bySize.isEmpty()) pool = bySize.toArray(new Signature[0]);
        }
        Signature origSig = null, patchedSig = null;
        int origOff = -1, patchedOff = -1, origCount = 0, patchedCount = 0;
        for (Signature s : pool) {
            for (int off : findAll(f, s.orig)) { origCount++; origSig = s; origOff = off; }
            for (int off : findAll(f, s.patched)) { patchedCount++; patchedSig = s; patchedOff = off; }
        }
        a.origHits = origCount;
        a.patchedHits = patchedCount;
        if (origCount == 1 && patchedCount == 0 && origOff % 4 == 0) {
            a.state = State.ORIGINAL;
            a.sig = origSig;
            a.regionOffset = origOff;
            a.knownOriginal = (KNOWN_SHA256.equals(a.sha256) && a.beqOffset() == KNOWN_BEQ_OFFSET)
                    || (origSig.verifiedSha != null && origSig.verifiedSha.equals(a.sha256) && a.beqOffset() == origSig.verifiedBeqOffset);
        } else if (patchedCount == 1 && origCount == 0 && patchedOff % 4 == 0) {
            a.state = State.PATCHED;
            a.sig = patchedSig;
            a.regionOffset = patchedOff;
        } else if (origCount + patchedCount > 1) {
            a.state = State.AMBIGUOUS;
        } else {
            a.state = State.UNSUPPORTED;
        }
        return a;
    }

    /** 원본에 4바이트 NOP을 적용한 사본. */
    public static byte[] applyPatch(byte[] original, Analysis a) {
        if (a.state != State.ORIGINAL) throw new IllegalStateException("원본 상태가 아닙니다");
        byte[] out = original.clone();
        System.arraycopy(NOP, 0, out, a.beqOffset(), 4);
        return out;
    }

    private static long u32le(byte[] f, int o) {
        return (f[o] & 0xffL) | ((f[o + 1] & 0xffL) << 8) | ((f[o + 2] & 0xffL) << 16) | ((f[o + 3] & 0xffL) << 24);
    }
    private static int u16le(byte[] f, int o) { return (f[o] & 0xff) | ((f[o + 1] & 0xff) << 8); }

    private static int indexOf(byte[] f, byte[] pat, int from) {
        outer:
        for (int i = Math.max(0, from); i + pat.length <= f.length; i++) {
            for (int j = 0; j < pat.length; j++) if (f[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }

    /**
     * handleAltAudioUpdate 로그 문자열을 참조하는 함수 안의 beq(패치 지점) 파일 오프셋을 찾는다. 못 찾으면 -1.
     * 안전하게: ELF LOAD 로 문자열 VA 계산 → 그 VA 를 가리키는 4바이트 정렬 워드가 정확히 1개 → 그 근처(600바이트)에서
     * "33ff2fe1 000050e3 <beq>" 가 정확히 1개일 때만, beq 워드가 BEQ/NOP 이면 그 오프셋을 돌려준다. 하나라도 어긋나면 -1(서명표로 폴백).
     */
    static int autoLocateBeq(byte[] f) {
        try {
            if (!isArmElf32(f) || f.length < 64) return -1;
            int phoff = (int) u32le(f, 28), phentsize = u16le(f, 42), phnum = u16le(f, 44);
            if (phoff <= 0 || phentsize < 32 || phnum <= 0 || (long) phoff + (long) phentsize * phnum > f.length) return -1;
            long[][] loads = new long[phnum][];
            int nl = 0;
            for (int i = 0; i < phnum; i++) {
                int e = phoff + phentsize * i;
                if (u32le(f, e) == 1) {  // PT_LOAD
                    loads[nl++] = new long[]{u32le(f, e + 4), u32le(f, e + 8), u32le(f, e + 16)}; // off, vaddr, filesz
                }
            }
            if (nl == 0) return -1;
            int sOff = indexOf(f, "handleAltAudioUpdate".getBytes(StandardCharsets.US_ASCII), 0);
            if (sOff < 0) return -1;
            long sVa = -1;
            for (int i = 0; i < nl; i++) {
                long off = loads[i][0], va = loads[i][1], fsz = loads[i][2];
                if (sOff >= off && sOff < off + fsz) { sVa = va + (sOff - off); break; }
            }
            if (sVa < 0) return -1;
            int ref = -1, refCount = 0;
            for (int i = 0; i + 4 <= f.length; i += 4) {
                if (u32le(f, i) == sVa) { refCount++; ref = i; if (refCount > 1) return -1; }
            }
            if (refCount != 1) return -1;
            byte[] pre = hex("33ff2fe1000050e3");  // beq 직전 두 명령(clz 결과 비교)
            int found = -1, cnt = 0, end = Math.min(f.length - 12, ref + 600);
            for (int i = ref; i <= end; i += 4) {
                boolean m = true;
                for (int j = 0; j < pre.length; j++) if (f[i + j] != pre[j]) { m = false; break; }
                if (!m) continue;
                int bo = i + 8;
                byte[] w = new byte[]{f[bo], f[bo + 1], f[bo + 2], f[bo + 3]};
                if (java.util.Arrays.equals(w, BEQ) || java.util.Arrays.equals(w, NOP)) { cnt++; found = bo; if (cnt > 1) return -1; }
            }
            return cnt == 1 ? found : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    public static boolean isArmElf32(byte[] f) {
        return f.length > 0x14 && f[0] == 0x7f && f[1] == 'E' && f[2] == 'L' && f[3] == 'F'
                && f[4] == 1 /* 32-bit */ && f[5] == 1 /* little endian */
                && (f[0x12] & 0xff) == 0x28 && f[0x13] == 0 /* EM_ARM */;
    }

    public static List<Integer> findAll(byte[] h, byte[] n) {
        List<Integer> r = new ArrayList<>();
        outer:
        for (int i = 0; i <= h.length - n.length; i++) {
            for (int j = 0; j < n.length; j++) if (h[i + j] != n[j]) continue outer;
            r.add(i);
        }
        return r;
    }

    public static String sha256(byte[] d) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(d);
            return toHex(h);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    public static byte[] hex(String s) {
        s = s.replace(" ", "");
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    public static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    public static String spacedHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) { if (i > 0) sb.append(' '); sb.append(String.format("%02x", b[i] & 0xff)); }
        return sb.toString();
    }

    /**
     * POSIX sed 'l' 출력(\ooo 8진수, \\ \a \b \f \n \r \t \v, 줄 끝 '$', 긴 줄은 끝의 '\'로 접힘)을 바이트로 되돌린다.
     * 마지막 줄에 개행이 없어도 sed는 '$'를 찍으므로 expectLen 만큼만 잘라 쓴다.
     * @return 해석된 바이트, 길이가 모자라면 null
     */
    public static byte[] parseSedL(String out, int expectLen) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        String[] lines = out.replace("\r", "").split("\n", -1);
        for (String line : lines) {
            if (line.isEmpty()) continue;
            boolean eol = false, cont = false;
            int end = line.length();
            int i = 0;
            while (i < end) {
                char c = line.charAt(i);
                if (c == '\\') {
                    if (i == end - 1) { cont = true; i++; break; }
                    char n = line.charAt(i + 1);
                    if (n >= '0' && n <= '7') {
                        if (i + 4 > end) return null;
                        int v = Integer.parseInt(line.substring(i + 1, i + 4), 8);
                        b.write(v);
                        i += 4;
                    } else {
                        switch (n) {
                            case '\\': b.write('\\'); break;
                            case 'a': b.write(7); break;
                            case 'b': b.write(8); break;
                            case 'f': b.write(12); break;
                            case 'n': b.write(10); break;
                            case 'r': b.write(13); break;
                            case 't': b.write(9); break;
                            case 'v': b.write(11); break;
                            default: b.write(n);
                        }
                        i += 2;
                    }
                } else if (c == '$' && i == end - 1) {
                    eol = true; i++;
                } else {
                    b.write(c & 0xff); i++;
                }
            }
            if (eol && !cont) b.write('\n');
        }
        byte[] r = b.toByteArray();
        if (r.length < expectLen) return null;
        byte[] t = new byte[expectLen];
        System.arraycopy(r, 0, t, 0, expectLen);
        return t;
    }

    public static boolean same(byte[] a, byte[] b) {
        return a != null && b != null && java.util.Arrays.equals(a, b);
    }

    public static String latin1(byte[] b) { return new String(b, StandardCharsets.ISO_8859_1); }
}
