package com.limelight;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.UnknownHostException;

import com.limelight.binding.PlatformBinding;
import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.computers.ComputerManagerService;
import com.limelight.grid.assets.DiskAssetLoader;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.http.PairingManager.PairState;
import com.limelight.nvstream.wol.WakeOnLanSender;
import com.limelight.preferences.GlPreferences;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.UiHelper;

import android.app.Activity;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.preference.PreferenceManager;
import android.widget.Toast;

import org.xmlpull.v1.XmlPullParserException;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import android.content.SharedPreferences;
import android.view.KeyEvent;
import com.limelight.nvstream.http.CouchProfile;

public class PcView extends Activity {
    private TvHome home;
    TvUpdater updater;

    boolean canOfferUpdate() {
        return inForeground && !automatic && !pairing && hasWindowFocus()
                && (modal == null || !modal.isShowing());
    }

    void refreshUpdates() {
        if (home.page == 2) home.render();
    }

    private SharedPreferences prefs;
    private android.app.Dialog modal;
    private volatile int request;
    private volatile okhttp3.Call pendingCode;

    private void cancelCode() {
        request++;
        okhttp3.Call call = pendingCode;
        if (call != null) call.cancel();
    }
    private boolean automatic, pairing;
    private ShortcutHelper shortcutHelper;
    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private volatile boolean freezeUpdates;
    private boolean runningPolling, inForeground, completeOnCreateCalled;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    ((ComputerManagerService.ComputerManagerBinder)binder);

            // Wait in a separate thread to avoid stalling the UI
            new Thread() {
                @Override
                public void run() {
                    // Wait for the binder to be ready
                    localBinder.waitForReady();

                    // Now make the binder visible
                    runOnUiThread(() -> {
                        if (isDestroyed()) return;
                        managerBinder = localBinder;
                        startComputerUpdates();
                    });

                    // Force a keypair to be generated early to avoid discovery delays
                    new AndroidCryptoProvider(PcView.this).getClientCertificate();
                }
            }.start();
        }

        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (home != null) home.render();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("tv", MODE_PRIVATE);
        automatic = savedInstanceState == null && prefs.getBoolean("auto", false);

        // Assume we're in the foreground when created to avoid a race
        // between binding to CMS and onResume()
        inForeground = true;

        // Create a GLSurfaceView to fetch GLRenderer unless we have
        // a cached result already.
        final GlPreferences glPrefs = GlPreferences.readPreferences(this);
        if (!glPrefs.savedFingerprint.equals(Build.FINGERPRINT) || glPrefs.glRenderer.isEmpty()) {
            GLSurfaceView surfaceView = new GLSurfaceView(this);
            surfaceView.setRenderer(new GLSurfaceView.Renderer() {
                @Override
                public void onSurfaceCreated(GL10 gl10, EGLConfig eglConfig) {
                    // Save the GLRenderer string so we don't need to do this next time
                    glPrefs.glRenderer = gl10.glGetString(GL10.GL_RENDERER);
                    glPrefs.savedFingerprint = Build.FINGERPRINT;
                    glPrefs.writePreferences();

                    LimeLog.info("Fetched GL Renderer: " + glPrefs.glRenderer);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            completeOnCreate();
                        }
                    });
                }

                @Override
                public void onSurfaceChanged(GL10 gl10, int i, int i1) {
                }

                @Override
                public void onDrawFrame(GL10 gl10) {
                }
            });
            setContentView(surfaceView);
        }
        else {
            LimeLog.info("Cached GL Renderer: " + glPrefs.glRenderer);
            completeOnCreate();
        }
    }

    private void completeOnCreate() {
        if (completeOnCreateCalled || isDestroyed()) return;
        completeOnCreateCalled = true;
        shortcutHelper = new ShortcutHelper(this);
        UiHelper.setLocale(this);
        PreferenceManager.setDefaultValues(this, R.xml.preferences, false);
        updater = new TvUpdater(this, prefs);
        home = new TvHome(this, prefs);
        if (inForeground) updater.resume();
        home.render();
        UiHelper.notifyNewRootView(this);
        bindService(new Intent(this, ComputerManagerService.class), serviceConnection, Service.BIND_AUTO_CREATE);
        home.root.postDelayed(() -> automatic = false, 15000);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) automatic = false;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (home != null && home.page != 0) home.open(0);
        else super.onBackPressed();
    }

    private void updateComputer(ComputerDetails pc) {
        if (freezeUpdates || !inForeground || pc.uuid == null) return;
        home.update(pc);
        if (automatic && hasWindowFocus() && pc.uuid.equals(prefs.getString("host", ""))
                && pc.state == ComputerDetails.State.ONLINE && pc.pairState == PairState.PAIRED
                && pc.serverCert != null && prefs.contains("app." + pc.uuid)) {
            automatic = false;
            int id = ++request;
            modal = home.prompt("Подключение к " + pc.name, "Диванный режим откроется через 5 секунд.",
                    null, null);
            modal.setOnCancelListener(d -> request++);
            home.root.postDelayed(() -> {
                if (id != request || !inForeground || !modal.isShowing()) return;
                boolean focused = modal.getWindow().getDecorView().hasWindowFocus();
                modal.dismiss();
                if (focused) connect(pc, true);
            }, 5000);
        }
    }

    void connect(ComputerDetails pc, boolean auto) {
        automatic = false;
        if (pairing) {
            Toast.makeText(this, "Дождитесь завершения сопряжения в Apollo.", Toast.LENGTH_LONG).show();
            return;
        }
        if (managerBinder == null || pc == null) return;
        if (pc.state != ComputerDetails.State.ONLINE || pc.activeAddress == null) {
            if (!auto) doWakeOnLan(pc);
            return;
        }
        if (pc.pairState != PairState.PAIRED || pc.serverCert == null) {
            if (!auto) doPair(pc);
            return;
        }
        int id = ++request;
        ComputerDetails target = new ComputerDetails(pc);
        String client = managerBinder.getUniqueId();
        int saved = prefs.getInt("app." + pc.uuid, 0);
        modal = home.prompt("Проверяем профиль", pc.name, null, null);
        modal.setOnCancelListener(d -> request++);
        new Thread(() -> {
            try {
                NvHTTP http = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(target),
                        target.httpsPort, client, target.serverCert, PlatformBinding.getCryptoProvider(this));
                ComputerDetails fresh = http.getComputerDetails(true);
                if (!target.uuid.equals(fresh.uuid) || fresh.pairState != PairState.PAIRED) throw new IOException();
                NvApp app = CouchProfile.find(http.getAppList());
                CouchProfile.Action action = CouchProfile.decide(app, fresh.runningGameId, saved, auto);
                runOnUiThread(() -> {
                    if (!endRequest(id)) return;
                    switch (action) {
                        case START: launch(target, app); break;
                        case CONFIRM:
                            modal = home.prompt("Открыть Steam Containers?", target.name + "  ·  Профиль №" + app.getAppId()
                                    + "\nПроверьте профиль в Apollo. Телевизор запомнит выбор для этого ПК.",
                                    "Запомнить и открыть", () -> launch(target, app));
                            break;
                        case MISSING: error("В Apollo нужен один профиль с точным именем Steam Containers."); break;
                        case BUSY: error("На ПК открыт другой сеанс. Его можно завершить на ПК."); break;
                        case CANCEL: error("Профиль изменился. Подключитесь вручную для подтверждения."); break;
                    }
                });
            } catch (IOException | XmlPullParserException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (endRequest(id)) error("Проверьте сеть, доступ в Apollo и сопряжение с ПК.");
                });
            }
        }).start();
    }

    private boolean endRequest(int id) {
        if (id != request || !inForeground || modal == null || !modal.isShowing()) return false;
        boolean focused = modal.getWindow().getDecorView().hasWindowFocus();
        modal.dismiss();
        return focused && managerBinder != null;
    }

    private void error(String message) {
        modal = home.prompt("Не удалось подключиться", message, null, null);
    }

    private void launch(ComputerDetails pc, NvApp app) {
        if (!inForeground || managerBinder == null) return;
        prefs.edit().putInt("app." + pc.uuid, app.getAppId()).apply();
        ServerHelper.doStart(this, app, pc, managerBinder);
    }

    void browse(ComputerDetails pc) {
        automatic = false;
        startActivity(new Intent(this, AppView.class)
                .putExtra(AppView.NAME_EXTRA, pc.name)
                .putExtra(AppView.UUID_EXTRA, pc.uuid)
                .putExtra(AppView.NEW_PAIR_EXTRA, false)
                .putExtra(AppView.SHOW_HIDDEN_APPS_EXTRA, false));
    }

    void forget(ComputerDetails pc) {
        if (managerBinder == null || pairing) return;
        modal = home.prompt("Удалить " + pc.name + "?", "Чтобы отозвать доступ телевизора, удалите его также в Apollo.",
                "Удалить", () -> {
                    if (managerBinder == null) return;
                    stopComputerUpdates(false);
                    managerBinder.removeComputer(pc);
                    new DiskAssetLoader(this).deleteAssetsForComputer(pc.uuid);
                    shortcutHelper.disableComputerShortcut(pc, getString(R.string.scut_deleted_pc));
                    SharedPreferences.Editor edit = prefs.edit().remove("app." + pc.uuid);
                    if (pc.uuid.equals(prefs.getString("host", ""))) edit.remove("host").remove("auto");
                    edit.apply();
                    home.remove(pc.uuid);
                    startComputerUpdates();
                });
    }

    private void startComputerUpdates() {
        // Only allow polling to start if we're bound to CMS, polling is not already running,
        // and our activity is in the foreground.
        if (!pairing && managerBinder != null && !runningPolling && inForeground) {
            freezeUpdates = false;
            managerBinder.startPolling(details -> {
                if (!freezeUpdates) runOnUiThread(() -> updateComputer(details));
            });
            runningPolling = true;
        }
    }

    private void stopComputerUpdates(boolean wait) {
        if (managerBinder != null) {
            if (!runningPolling) {
                return;
            }

            freezeUpdates = true;

            managerBinder.stopPolling();

            if (wait) {
                managerBinder.waitForPollingStopped();
            }

            runningPolling = false;
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        if (completeOnCreateCalled) {
            unbindService(serviceConnection);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this);

        inForeground = true;
        if (home != null) {
            updater.resume();
            home.render();
        }
        startComputerUpdates();
    }

    @Override
    protected void onPause() {
        super.onPause();

        inForeground = false;
        if (updater != null) updater.pause();
        automatic = false;
        cancelCode();
        if (modal != null) modal.dismiss();
        stopComputerUpdates(false);
    }

    @Override
    protected void onStop() {
        super.onStop();

        Dialog.closeDialogs();
    }

    private void doPair(final ComputerDetails computer) {
        if (computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.pair_pc_offline), Toast.LENGTH_SHORT).show();
            return;
        }
        if (managerBinder == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.error_manager_not_running), Toast.LENGTH_LONG).show();
            return;
        }

        pairing = true;
        stopComputerUpdates(false);
        int id = ++request;
        modal = home.prompt("Сопряжение", computer.name, null, null);
        modal.setOnCancelListener(d -> cancelCode());
        new Thread(new Runnable() {
            @Override
            public void run() {
                NvHTTP httpConn;
                String message;
                boolean success = false;
                try {
                    managerBinder.waitForPollingStopped();

                    httpConn = new NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer),
                            computer.httpsPort, managerBinder.getUniqueId(), computer.serverCert,
                            PlatformBinding.getCryptoProvider(PcView.this));
                    if (computer.serverCert != null && httpConn.getPairState() == PairState.PAIRED) {
                        message = null;
                        success = true;
                    }
                    else {
                        final String pinStr = PairingManager.generatePinString();

                        PairingManager pm = httpConn.getPairingManager();

                        String info = httpConn.getServerInfo(true);
                        if (request != id || !computer.uuid.equals(httpConn.getComputerDetails(info).uuid)) {
                            throw new IOException();
                        }
                        PairState pairState = pm.pair(info, pinStr, new okhttp3.EventListener() {
                            @Override
                            public void callStart(okhttp3.Call call) {
                                pendingCode = call;
                                if (request != id) call.cancel();
                            }

                            @Override
                            public void requestHeadersEnd(okhttp3.Call call, okhttp3.Request sent) {
                                runOnUiThread(() -> {
                                    if (id != request || !inForeground || pendingCode != call) return;
                                    modal.dismiss();
                                    modal = home.prompt("Введите код на ПК «" + computer.name + "»",
                                            "Steam Containers → Настройки → Трансляция на ТВ → Добавить телевизор. Оставьте код открытым.",
                                            pinStr, null);
                                    modal.setOnCancelListener(d -> cancelCode());
                                });
                            }

                            @Override
                            public void callEnd(okhttp3.Call call) {
                                pendingCode = null;
                            }

                            @Override
                            public void callFailed(okhttp3.Call call, IOException error) {
                                pendingCode = null;
                            }
                        });
                        if (pairState == PairState.PIN_WRONG) {
                            message = getResources().getString(R.string.pair_incorrect_pin);
                        }
                        else if (pairState == PairState.FAILED) {
                            if (computer.runningGameId != 0) {
                                message = getResources().getString(R.string.pair_pc_ingame);
                            }
                            else {
                                message = getResources().getString(R.string.pair_fail);
                            }
                        }
                        else if (pairState == PairState.ALREADY_IN_PROGRESS) {
                            message = getResources().getString(R.string.pair_already_in_progress);
                        }
                        else if (pairState == PairState.PAIRED) {
                            message = null;
                            success = true;

                            // Pin this certificate for later HTTPS use
                            managerBinder.getComputer(computer.uuid).serverCert = pm.getPairedCert();

                            // Invalidate reachability information after pairing to force
                            // a refresh before reading pair state again
                            managerBinder.invalidateStateForComputer(computer.uuid);
                        }
                        else {
                            // Should be no other values
                            message = null;
                        }
                    }
                } catch (UnknownHostException e) {
                    message = getResources().getString(R.string.error_unknown_host);
                } catch (FileNotFoundException e) {
                    message = getResources().getString(R.string.error_404);
                } catch (XmlPullParserException | IOException | RuntimeException e) {
                    message = e instanceof java.net.SocketTimeoutException
                            ? "Время ожидания истекло. Выберите ПК ещё раз и введите новый код в Steam Containers."
                            : "Сопряжение прервано. Выберите ПК повторно и введите новый код в Steam Containers.";
                }

                final String result = message;
                final boolean paired = success;
                runOnUiThread(() -> {
                    pairing = false;
                    if (isDestroyed()) return;
                    startComputerUpdates();
                    if (request != id || !inForeground) return;
                    modal.dismiss();
                    if (paired) {
                        Toast.makeText(PcView.this, "Сопряжение выполнено. Выберите «Подключиться».", Toast.LENGTH_LONG).show();
                    } else error(result == null ? "Проверьте раздел «Трансляция на ТВ» в Steam Containers на ПК." : result);
                });
            }
        }).start();
    }

    private void doWakeOnLan(final ComputerDetails computer) {
        if (computer.state == ComputerDetails.State.ONLINE) {
            Toast.makeText(PcView.this, getResources().getString(R.string.wol_pc_online), Toast.LENGTH_SHORT).show();
            return;
        }

        if (computer.macAddress == null) {
            Toast.makeText(PcView.this, getResources().getString(R.string.wol_no_mac), Toast.LENGTH_SHORT).show();
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                String message;
                try {
                    WakeOnLanSender.sendWolPacket(computer);
                    message = getResources().getString(R.string.wol_waking_msg);
                } catch (IOException e) {
                    message = getResources().getString(R.string.wol_fail);
                }

                final String toastMessage = message;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(PcView.this, toastMessage, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    public static class ComputerObject {
        public ComputerDetails details;

        public ComputerObject(ComputerDetails details) {
            if (details == null) {
                throw new IllegalArgumentException("details must not be null");
            }
            this.details = details;
        }

        @Override
        public String toString() {
            return details.name;
        }
    }
}
