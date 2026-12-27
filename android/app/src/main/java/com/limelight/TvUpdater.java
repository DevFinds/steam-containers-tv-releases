package com.limelight;

import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class TvUpdater {
    private static final long INTERVAL = TimeUnit.HOURS.toMillis(12);
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followSslRedirects(false).callTimeout(3, TimeUnit.MINUTES)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build();

    private final PcView activity;
    private final SharedPreferences prefs;
    private volatile Call call;
    private volatile int generation;
    private boolean running, manual, awaitingPermission;
    private Dialog dialog;
    private String ready;

    TvUpdater(PcView activity, SharedPreferences prefs) {
        this.activity = activity;
        this.prefs = prefs;
    }

    boolean enabled() {
        return prefs.getBoolean("updates.auto", true);
    }

    String status() {
        if (running) return "Проверка и загрузка…";
        return ready == null ? "Версия " + BuildConfig.VERSION_NAME : "Установить " + ready;
    }

    void toggle() {
        boolean enable = !enabled();
        prefs.edit().putBoolean("updates.auto", enable).remove("updates.checked").apply();
        if (enable) check(false);
        else if (running && !manual) pause();
    }

    void resume() {
        if (awaitingPermission) {
            awaitingPermission = false;
            if (canInstall()) install();
            else notice("Установка не разрешена. Обновление доступно в настройках.");
        } else if (enabled()) check(false);
    }

    void pause() {
        generation++;
        Call active = call;
        if (active != null) active.cancel();
        running = false;
        if (dialog != null) dialog.dismiss();
    }

    void check(boolean user) {
        if (running) {
            if (user) {
                manual = true;
                notice("Уже проверяем обновления");
            }
            return;
        }
        if (user && ready != null && UpdateProvider.apk(activity).isFile()) {
            offer();
            return;
        }
        long age = System.currentTimeMillis() - prefs.getLong("updates.checked", 0);
        String cached = prefs.getString("updates.version", "");
        boolean recent = age >= 0 && age < INTERVAL;
        long retry = prefs.getLong("updates.retry", 0) - System.currentTimeMillis();
        if (!user && retry > 0 && retry <= TimeUnit.MINUTES.toMillis(30)) return;
        if (!user && recent && cached.isEmpty()) return;
        if (!user && recent && ready != null && UpdateProvider.apk(activity).isFile()) return;

        int id = ++generation;
        manual = user;
        running = true;
        new Thread(() -> {
            String result = null;
            String error = null;
            File file = UpdateProvider.apk(activity);
            try {
                if (!user && recent && !cached.isEmpty() && file.isFile()
                        && UpdatePolicy.newer(cached, BuildConfig.VERSION_NAME)) {
                    verify(file, cached);
                    result = cached;
                } else {
                    result = fetch(id, file);
                }
            } catch (SecurityException e) {
                error = "APK несовместим. Проверьте пакет, версию и ключ подписи.";
            } catch (Exception e) {
                error = "Не удалось получить или проверить выпуск GitHub. Повторите позже.";
            }
            String version = result, failure = error;
            activity.runOnUiThread(() -> {
                if (id != generation || activity.isFinishing() || activity.isDestroyed()) return;
                running = false;
                ready = version;
                if (failure == null) {
                    SharedPreferences.Editor edit = prefs.edit().putString("updates.version", version == null ? "" : version);
                    if (user || !recent) edit.putLong("updates.checked", System.currentTimeMillis());
                    edit.remove("updates.retry").apply();
                } else prefs.edit().remove("updates.version").remove("updates.checked")
                        .putLong("updates.retry", System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(30)).apply();
                activity.refreshUpdates();
                if (manual && failure != null) notice(failure);
                else if (manual && version == null) notice("Для этой сборки нет нового выпуска");
                else if (version != null && activity.canOfferUpdate()) offer();
            });
        }, "TV-Update").start();
    }

    private Response get(String url, int id) throws IOException {
        Call next = HTTP.newCall(new Request.Builder().url(url)
                .header("User-Agent", "Steam-Containers-TV/" + BuildConfig.VERSION_NAME).build());
        call = next;
        if (id != generation) throw new IOException();
        Response response = next.execute();
        if (response.code() != 200 || !response.request().url().isHttps()) {
            response.close();
            throw new IOException();
        }
        return response;
    }

    private String fetch(int id, File file) throws Exception {
        JSONObject release;
        try (Response response = get(UpdatePolicy.LATEST, id);
             InputStream in = response.body().byteStream()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (data.size() + n > 512 * 1024) throw new IOException();
                data.write(buffer, 0, n);
            }
            release = new JSONObject(data.toString("UTF-8"));
        }
        String tag = release.getString("tag_name");
        if (release.getBoolean("draft") || release.getBoolean("prerelease") || !tag.startsWith("v")) throw new IOException();
        String version = tag.substring(1);
        if (!UpdatePolicy.newer(version, BuildConfig.VERSION_NAME)) return null;
        JSONArray assets = release.getJSONArray("assets");
        String url = UpdatePolicy.url(version, BuildConfig.DEBUG);
        JSONObject asset = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject item = assets.getJSONObject(i);
            if (!UpdatePolicy.asset(version, BuildConfig.DEBUG).equals(item.getString("name"))) continue;
            if (asset != null || !url.equals(item.getString("browser_download_url"))) throw new IOException();
            asset = item;
        }
        if (asset == null) return null;
        long bytes = asset.getLong("size");
        String digest = asset.getString("digest");
        if (!UpdatePolicy.valid(digest, bytes)) throw new IOException();
        File part = File.createTempFile("update-", ".apk", activity.getCacheDir());
        try {
            try (Response response = get(url, id);
                 FileOutputStream output = new FileOutputStream(part)) {
                UpdatePolicy.copy(response.body().byteStream(), output, bytes, digest);
            }
            verify(part, version);
            if (id != generation || !part.renameTo(file)) throw new IOException();
            return version;
        } finally {
            part.delete();
        }
    }

    private static Signature[] signatures(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.signingInfo.getApkContentsSigners() : info.signatures;
    }

    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private void verify(File file, String version) throws PackageManager.NameNotFoundException {
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo here = pm.getPackageInfo(activity.getPackageName(), flags);
        PackageInfo next = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (next == null || !here.packageName.equals(next.packageName) || !version.equals(next.versionName)
                || code(next) <= code(here) || signatures(here) == null || signatures(here).length == 0
                || !Arrays.equals(signatures(here), signatures(next))) throw new SecurityException();
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls();
    }

    private void offer() {
        boolean allowed = canInstall();
        dialog = new TvPanel(activity).prompt("Обновление " + ready,
                allowed ? "APK проверен. Android запросит подтверждение установки."
                        : "Разрешите установку приложений из этого источника и вернитесь на этот экран.",
                allowed ? "Установить" : "Разрешить", () -> {
                    if (allowed) install();
                    else {
                        try {
                            awaitingPermission = true;
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName())));
                        } catch (RuntimeException e) {
                            awaitingPermission = false;
                            notice("Откройте настройки безопасности ТВ и разрешите установку для Steam Containers TV.");
                        }
                    }
                });
    }

    private void install() {
        if (ready == null || !UpdateProvider.apk(activity).isFile()) {
            notice("Повторите проверку обновлений.");
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(UpdateProvider.uri(activity), UpdateProvider.MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException e) {
            notice("Не удалось открыть установщик Android.");
        }
    }

    private void notice(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }
}
