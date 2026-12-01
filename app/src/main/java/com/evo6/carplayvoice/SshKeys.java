package com.evo6.carplayvoice;

import com.evo6.carplayvoice.core.Engine;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 공개키 로그인용 SSH 키.
 * - 앱 키: 처음 필요할 때 앱이 만든다(RSA 3072). 공개키를 헤드유닛에 등록하면 비밀번호 없이 들어간다.
 * - 가져온 키: 사용자가 가진 개인키 파일(암호 없는 OpenSSH/PEM 형식).
 * 둘 다 앱 내부 저장소에만 있고 밖으로 나가지 않는다.
 */
public final class SshKeys {
    private final File dir, appPrv, appPub, userPrv;

    public SshKeys(File dir) {
        this.dir = dir;
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        appPrv = new File(dir, "app_key");
        appPub = new File(dir, "app_key.pub");
        userPrv = new File(dir, "user_key");
    }

    public synchronized String appPublicKey() throws Exception {
        if (!appPrv.exists() || !appPub.exists()) {
            KeyPair kp = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 3072);
            try (OutputStream os = new FileOutputStream(appPrv)) { kp.writePrivateKey(os); }
            try (OutputStream os = new FileOutputStream(appPub)) { kp.writePublicKey(os, "carplay-voice-patcher"); }
            kp.dispose();
        }
        return new String(Engine.readFile(appPub), StandardCharsets.US_ASCII).trim();
    }

    public synchronized void importUser(byte[] data) throws Exception {
        KeyPair kp;
        try {
            kp = KeyPair.load(new JSch(), data, null);
        } catch (Exception e) {
            throw new Engine.Abort("개인키 파일을 읽을 수 없습니다: " + e.getMessage());
        }
        boolean enc = kp.isEncrypted();
        kp.dispose();
        if (enc) throw new Engine.Abort("암호가 걸린 개인키는 지원하지 않습니다. 암호 없는 키를 써 주세요.");
        try (OutputStream os = new FileOutputStream(userPrv)) { os.write(data); }
    }

    public synchronized boolean hasUser() { return userPrv.exists(); }

    public synchronized void deleteUser() {
        //noinspection ResultOfMethodCallIgnored
        userPrv.delete();
    }

    /** 접속에 쓸 개인키들: 가져온 키 → 앱 키 순서. */
    public synchronized List<byte[]> load() {
        List<byte[]> r = new ArrayList<>();
        for (File f : new File[]{userPrv, appPrv}) {
            try { if (f.exists()) r.add(Engine.readFile(f)); } catch (Exception ignored) {}
        }
        return r;
    }
}
