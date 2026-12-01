package com.evo6.carplayvoice.core;

/**
 * BMW 진단(HSFZ) 채널로 헤드유닛을 재시작한다.
 * Advanced Installer의 "헤드유닛 재시작"과 같은 방식: UDS ECUReset(0x11 0x01)을
 * 헤드유닛 ECU(0x63)에 TCP 6801(HSFZ)로 한 번 보낸다.
 *
 * HSFZ 프레임: [payloadLen:4 BE][controlWord:2][source:1][target:1][UDS...]
 *  - payloadLen = source+target+UDS 길이 (컨트롤워드는 헤더라 길이에 안 들어감)
 *  - controlWord 0x0001 = 진단 요청
 *
 * Android 의존성이 없어 PC에서 프레임 생성/해석을 테스트할 수 있다.
 */
public final class DiagReset {
    private DiagReset() {}

    public static final int PORT = 6801;
    public static final int ECU_HEAD_UNIT = 0x63;   // 헤드유닛
    public static final int TESTER = 0xF4;          // 외부 테스터 주소
    public static final int CW_REQUEST = 0x0001;
    public static final int CW_ACK = 0x0002;
    public static final byte[] UDS_ECU_RESET = {0x11, 0x01}; // ECUReset, hardReset

    /** ECU 리셋 요청 프레임 (하드 리셋 0x01). */
    public static byte[] ecuResetFrame() {
        return ecuResetFrame(0x01);
    }

    /** ECU 리셋 요청 프레임. sub: 0x01 하드, 0x02 keyOffOn, 0x03 소프트. */
    public static byte[] ecuResetFrame(int sub) {
        return frame(CW_REQUEST, TESTER, ECU_HEAD_UNIT, new byte[]{0x11, (byte) sub});
    }

    public static byte[] frame(int controlWord, int src, int tgt, byte[] uds) {
        int payloadLen = 2 + uds.length;
        byte[] f = new byte[6 + payloadLen];
        f[0] = (byte) (payloadLen >>> 24);
        f[1] = (byte) (payloadLen >>> 16);
        f[2] = (byte) (payloadLen >>> 8);
        f[3] = (byte) payloadLen;
        f[4] = (byte) (controlWord >>> 8);
        f[5] = (byte) controlWord;
        f[6] = (byte) src;
        f[7] = (byte) tgt;
        System.arraycopy(uds, 0, f, 8, uds.length);
        return f;
    }

    public enum Verdict { ACKED, POSITIVE, NEGATIVE, UNKNOWN }

    /**
     * 받은 바이트들에서 응답을 해석한다(여러 HSFZ 프레임이 이어져 올 수 있음).
     * - UDS 0x51(=0x11+0x40) → POSITIVE(재시작 수락)
     * - UDS 0x7F 0x11 → NEGATIVE(거부)
     * - 컨트롤워드 ACK만 → ACKED
     */
    public static Verdict interpret(byte[] resp) {
        if (resp == null || resp.length < 6) return Verdict.UNKNOWN;
        boolean acked = false;
        int i = 0;
        while (i + 6 <= resp.length) {
            long len = ((resp[i] & 0xffL) << 24) | ((resp[i + 1] & 0xffL) << 16)
                    | ((resp[i + 2] & 0xffL) << 8) | (resp[i + 3] & 0xffL);
            int cw = ((resp[i + 4] & 0xff) << 8) | (resp[i + 5] & 0xff);
            int body = i + 6;
            int bodyLen = (int) Math.min(len, resp.length - body);
            if (cw == CW_ACK) acked = true;
            // body: [src][tgt][uds...]
            if (bodyLen >= 3) {
                int uds0 = resp[body + 2] & 0xff;
                if (uds0 == 0x51) return Verdict.POSITIVE;
                if (uds0 == 0x7f) return Verdict.NEGATIVE;
            }
            if (len <= 0 || body + bodyLen > resp.length) break;
            i = body + bodyLen;
        }
        return acked ? Verdict.ACKED : Verdict.UNKNOWN;
    }
}
