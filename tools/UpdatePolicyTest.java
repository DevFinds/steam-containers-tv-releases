package com.limelight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class UpdatePolicyTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void reject(byte[] data, long size, String digest) throws Exception {
        try {
            UpdatePolicy.copy(new ByteArrayInputStream(data), new ByteArrayOutputStream(), size, digest);
            throw new AssertionError();
        } catch (IOException expected) {
            // Отказ при нарушении целостности обязателен.
        }
    }

    public static void main(String[] args) throws Exception {
        check(UpdatePolicy.newer("0.10.0", "0.9.9"));
        check(!UpdatePolicy.newer("1.2.3", "1.2.3"));
        check(!UpdatePolicy.newer("0.9.9", "1.0.0"));
        for (String invalid : new String[]{"", "1.2", "1.2.3-beta", "1.2.3/../", "01.2.3", "99999999999.0.1"}) {
            try {
                UpdatePolicy.newer(invalid, "1.0.0");
                throw new AssertionError(invalid);
            } catch (IOException expected) {
                // Поддерживается только стабильная версия из трёх чисел.
            }
        }
        check(UpdatePolicy.url("1.0.0", true).endsWith("/v1.0.0/Steam-Containers-TV-1.0.0-debug.apk"));
        check(UpdatePolicy.url("1.0.0", false).endsWith("/v1.0.0/Steam-Containers-TV-1.0.0.apk"));
        byte[] abc = {97, 98, 99};
        String hash = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        reject(abc, 0, hash);
        reject(abc, 2, hash);
        reject(abc, 4, hash);
        reject(abc, UpdatePolicy.LIMIT + 1, hash);
        reject(abc, 3, "sha256:");
        reject(new byte[]{97, 98, 100}, 3, hash);
        UpdatePolicy.copy(new ByteArrayInputStream(abc), new ByteArrayOutputStream(), 3, hash);
        if (args.length == 2) {
            Path apk = Path.of(args[0]);
            try (var stream = Files.newInputStream(apk)) {
                UpdatePolicy.copy(stream, java.io.OutputStream.nullOutputStream(), Files.size(apk), "sha256:" + args[1]);
            }
        }
        System.out.println("OK");
    }
}
