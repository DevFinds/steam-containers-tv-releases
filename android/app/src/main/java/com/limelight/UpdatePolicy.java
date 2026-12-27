package com.limelight;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

final class UpdatePolicy {
    static final String REPO = "DevFinds/steam-containers-tv-releases";
    static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    static final long LIMIT = 128L * 1024 * 1024;
    private static final Pattern VERSION = Pattern.compile("(0|[1-9][0-9]{0,7})(\\.(0|[1-9][0-9]{0,7})){2}");

    static boolean newer(String version, String current) throws IOException {
        if (!VERSION.matcher(version).matches() || !VERSION.matcher(current).matches()) throw new IOException();
        String[] a = version.split("\\.");
        String[] b = current.split("\\.");
        for (int i = 0; i < 3; i++) {
            int diff = Integer.parseInt(a[i]) - Integer.parseInt(b[i]);
            if (diff != 0) return diff > 0;
        }
        return false;
    }

    static String asset(String version, boolean debug) {
        return "Steam-Containers-TV-" + version + (debug ? "-debug" : "") + ".apk";
    }

    static String url(String version, boolean debug) {
        return "https://github.com/" + REPO + "/releases/download/v" + version + "/" + asset(version, debug);
    }

    static boolean valid(String digest, long bytes) {
        return bytes > 0 && bytes <= LIMIT && digest.matches("sha256:[a-f0-9]{64}");
    }

    static void copy(InputStream input, OutputStream output, long size, String digest) throws IOException {
        if (!valid(digest, size)) throw new IOException();
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        byte[] buffer = new byte[32768];
        long received = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            received += n;
            if (received > size) throw new IOException();
            sha.update(buffer, 0, n);
            output.write(buffer, 0, n);
        }
        StringBuilder actual = new StringBuilder("sha256:");
        for (byte b : sha.digest()) actual.append(Integer.toHexString((b & 255) + 256).substring(1));
        if (received != size || !digest.equals(actual.toString())) throw new IOException();
    }
}
