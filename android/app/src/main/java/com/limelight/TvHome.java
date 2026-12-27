package com.limelight;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager.PairState;
import com.limelight.preferences.AddComputerManually;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.StreamSettings;

import java.util.LinkedHashMap;
import java.util.Map;

final class TvHome extends TvPanel {
    private final PcView pcView;
    private final SharedPreferences prefs, local;
    private final Map<String, ComputerDetails> hosts = new LinkedHashMap<>();
    private String selected;
    private PreferenceConfiguration config;
    final LinearLayout root;
    int page;
    private static final String[] TABS = {"Компьютеры", "Качество", "Настройки"};

    TvHome(PcView activity, SharedPreferences prefs) {
        super(activity);
        pcView = activity;
        this.prefs = prefs;
        local = PreferenceManager.getDefaultSharedPreferences(activity);
        selected = prefs.getString("host", "");
        root = box(false);
        root.setPadding(dp(48), dp(18), dp(48), dp(14));
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{0xff223955, 0xff0e1520, 0xff060709, 0xff030303}));
        activity.setContentView(root);
    }

    void update(ComputerDetails pc) {
        ComputerDetails old = hosts.put(pc.uuid, new ComputerDetails(pc));
        if (old != null && old.state == pc.state && old.pairState == pc.pairState
                && old.name.equals(pc.name) && java.util.Objects.equals(old.activeAddress, pc.activeAddress)) return;
        if (page != 1) render();
    }

    void remove(String uuid) {
        hosts.remove(uuid);
        if (uuid.equals(selected)) selected = "";
        open(0);
    }

    void open(int tab) {
        page = tab;
        render("primary");
    }

    void render() {
        View focus = root.findFocus();
        render(focus == null ? "primary" : focus.getTag());
    }

    private void render(Object focus) {
        root.removeAllViews();
        config = PreferenceConfiguration.readPreferences(activity);
        LinearLayout bar = add(root, box(true), FILL, 44, 0);
        add(bar, new ImageView(activity), 32, 32, 0).setImageResource(R.mipmap.sc_launcher);
        add(bar, label("Steam Containers TV", 16, WHITE), WRAP, FILL, 10);
        add(bar, new View(activity), 0, 1, 0);
        for (int i = 0; i < TABS.length; i++) {
            int tab = i;
            TextView t = add(bar, button(TABS[i], () -> open(tab)), WRAP, 38, 6);
            t.setTag("tab" + i);
            style(t, i == page ? 0x442d72c5 : 0, i == page ? BLUE : 0);
            t.setTextColor(i == page ? WHITE : MUTED);
        }
        add(bar, new View(activity), 0, 1, 0);
        TextClock clock = add(bar, new TextClock(activity), WRAP, WRAP, 0);
        clock.setTextColor(WHITE);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextSize(17);
        ComputerDetails pc = hosts.get(selected);
        if (pc == null && !hosts.isEmpty()) pc = hosts.values().iterator().next();
        if (page == 0) computers(pc);
        else options(pc);
        add(root, label("OK   Выбрать        ○   Назад", 13, MUTED), FILL, 24, 10);
        View destination = focus == null ? null : root.findViewWithTag(focus);
        if (destination == null) destination = root.findViewWithTag("primary");
        destination.requestFocus();
    }

    private boolean online(ComputerDetails pc) {
        return pc != null && pc.state == ComputerDetails.State.ONLINE;
    }

    private void manual() {
        activity.startActivity(new Intent(activity, AddComputerManually.class));
    }

    private void computers(ComputerDetails pc) {
        LinearLayout hero = add(root, box(false), FILL, 0, 0);
        String status = pc == null ? "Поиск в локальной сети" : online(pc) ? "В сети" : "Нет связи";
        if (pc != null && pc.activeAddress != null) status += "   ·   " + pc.activeAddress.address;
        add(hero, label("●   " + status, 15, online(pc) ? GREEN : MUTED), FILL, WRAP, 0);
        TextView title = add(hero, label(pc == null ? "Добавьте компьютер" : pc.name, 46, WHITE), FILL, WRAP, 5);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        String detail = pc == null ? "Запустите Apollo на ПК или укажите его IP-адрес вручную."
                : "Диванный режим    ·    " + config.height + "p    ·    " + config.fps + " кадров/с    ·    " + codec();
        add(hero, label(detail, 16, MUTED), FILL, WRAP, 4);
        LinearLayout actions = add(hero, box(true), FILL, 46, 22);
        String action = pc == null ? "Добавить ПК" : !online(pc) ? "Разбудить ПК"
                : pc.pairState == PairState.PAIRED ? "Подключиться" : "Сопряжение";
        add(actions, button(action, () -> {
            if (pc == null) manual();
            else pcView.connect(pc, false);
        }), 176, FILL, 0).setTag("primary");
        add(actions, button("Качество", () -> open(1)), 135, FILL, 10).setTag("quality");
        add(root, label("Мои компьютеры", 18, WHITE), FILL, 30, 0);
        HorizontalScrollView scroll = add(root, new HorizontalScrollView(activity), FILL, 82, 8);
        scroll.setFocusable(false);
        LinearLayout cards = box(true);
        scroll.addView(cards);
        for (ComputerDetails item : hosts.values()) {
            TextView card = add(cards, button(item.name + "\n" + (online(item) ? "●  В сети" : "○  Нет связи"), () -> {
                selected = item.uuid;
                open(0);
            }), 196, FILL, cards.getChildCount() == 0 ? 0 : 10);
            card.setTag("pc" + item.uuid);
            card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            card.setMaxLines(2);
            card.setEllipsize(TextUtils.TruncateAt.END);
            style(card, 0xff11151c, item == pc ? BLUE : 0xff252d38);
        }
        add(cards, button("＋   Добавить ПК", this::manual), 175, FILL, hosts.isEmpty() ? 0 : 10).setTag("add");
    }

    private String codec() {
        switch (config.videoFormat) {
            case FORCE_AV1: return "AV1";
            case FORCE_HEVC: return "HEVC";
            case FORCE_H264: return "H.264";
            default: return "Авто";
        }
    }

    private void options(ComputerDetails pc) {
        add(root, label(page == 1 ? "Качество трансляции" : "Настройки", 33, WHITE), FILL, 52, 16);
        LinearLayout columns = add(root, box(true), FILL, 0, 10);
        ScrollView scroll = add(columns, new ScrollView(activity), 0, FILL, 0);
        scroll.setFocusable(false);
        LinearLayout rows = box(false);
        scroll.addView(rows);
        TextView help = add(columns, label("", 16, MUTED), 285, FILL, 22);
        help.setBackground(surface(0xcc111822, 0));
        help.setPadding(dp(20), dp(22), dp(20), dp(20));
        help.setGravity(Gravity.TOP);
        if (page == 1) {
            row(rows, help, "Разрешение", config.width + " × " + config.height,
                    "Для первого подключения попробуйте 1920 × 1080. При смене разрешения или частоты битрейт пересчитывается.",
                    () -> cycle("list_resolution", "1280x720", "1920x1080", "2560x1440", "3840x2160"));
            row(rows, help, "Частота кадров", config.fps + " кадров/с", "Выберите частоту, которую поддерживает телевизор.",
                    () -> cycle("list_fps", "30", "60", "90", "120"));
            row(rows, help, "Битрейт", config.bitrate + " Кбит/с", "Если изображение замирает, уменьшите битрейт. Точное значение доступно в расширенных настройках.", () -> {
                int next = 5000;
                for (int n : new int[]{5000, 10000, 20000, 30000, 50000, 80000, 100000}) {
                    if (n > config.bitrate) { next = n; break; }
                }
                local.edit().putInt("seekbar_bitrate_kbps", next).apply();
            });
            row(rows, help, "Видеокодек", codec(), "В режиме «Авто» клиент сам выбирает совместимый кодек.",
                    () -> cycle("video_format", "auto", "neverh265", "forceh265", "forceav1"));
            row(rows, help, "HDR", state(config.enableHdr), "Требуется совместимый экран, декодер и поддержка HDR на ПК.",
                    () -> local.edit().putBoolean("checkbox_enable_hdr", !config.enableHdr).apply());
        } else {
            row(rows, help, "Основной ПК", hostName(), "Выберите компьютер на главном экране и нажмите здесь, чтобы назначить его основным.",
                    () -> {
                        if (pc != null) {
                            selected = pc.uuid;
                            prefs.edit().putString("host", selected).remove("auto").apply();
                        }
                    });
            row(rows, help, "Автоподключение", state(prefs.getBoolean("auto", false)),
                    "Для основного ПК после подтверждения профиля. При открытии приложения будет 5 секунд на отмену.", () -> {
                if (prefs.contains("app." + prefs.getString("host", ""))) {
                    prefs.edit().putBoolean("auto", !prefs.getBoolean("auto", false)).apply();
                } else Toast.makeText(activity, "Подключитесь вручную и назначьте основной ПК.", Toast.LENGTH_LONG).show();
            });
            row(rows, help, "Обновление", pcView.updater.status(),
                    "Проверить GitHub Releases. Если обновление уже загружено, можно открыть установщик Android.",
                    () -> pcView.updater.check(true));
            row(rows, help, "Автообновление", state(pcView.updater.enabled()),
                    "Проверять и скачивать новые версии при открытии приложения раз в 12 часов. Установка только с подтверждением.",
                    pcView.updater::toggle);
            row(rows, help, "Звук на ПК", state(config.playHostAudio), "Дополнительно воспроизводить звук на компьютере.",
                    () -> local.edit().putBoolean("checkbox_host_audio", !config.playHostAudio).apply());
            row(rows, help, "Статистика", state(config.enablePerfOverlay), "Показывать данные о сети и декодировании во время игры.",
                    () -> local.edit().putBoolean("checkbox_enable_perf_overlay", !config.enablePerfOverlay).apply());
            row(rows, help, "Расширенные настройки", "›", "Открыть все параметры клиента Moonlight.",
                    () -> activity.startActivity(new Intent(activity, StreamSettings.class)));
            if (online(pc) && pc.pairState == PairState.PAIRED) {
                row(rows, help, "Приложения Apollo", "›", "Ручной выбор приложения на выбранном ПК.",
                        () -> pcView.browse(pc));
                row(rows, help, "Сбросить профиль", pc.name, "При следующем подключении подтверждение потребуется заново.",
                        () -> {
                            SharedPreferences.Editor edit = prefs.edit().remove("app." + pc.uuid);
                            if (pc.uuid.equals(prefs.getString("host", ""))) edit.remove("auto");
                            edit.apply();
                        });
            }
            if (pc != null) row(rows, help, "Удалить ПК", pc.name, "Забыть выбранный компьютер и его профиль на этом телевизоре.",
                    () -> pcView.forget(pc));
        }
    }

    private String hostName() {
        ComputerDetails host = hosts.get(prefs.getString("host", ""));
        return host == null ? "Не выбран" : host.name;
    }

    private String state(boolean enabled) {
        return enabled ? "Вкл." : "Выкл.";
    }

    private void cycle(String key, String... options) {
        String current = local.getString(key, key.equals("list_fps") ? String.valueOf(config.fps)
                : key.equals("list_resolution") ? config.width + "x" + config.height : "auto");
        int index = java.util.Arrays.asList(options).indexOf(current);
        String next = options[(index + 1) % options.length];
        SharedPreferences.Editor edit = local.edit().putString(key, next);
        if (key.equals("list_fps") || key.equals("list_resolution")) {
            String resolution = key.equals("list_resolution") ? next : config.width + "x" + config.height;
            String fps = key.equals("list_fps") ? next : String.valueOf(config.fps);
            edit.putInt("seekbar_bitrate_kbps", PreferenceConfiguration.getDefaultBitrate(resolution, fps));
        }
        edit.apply();
    }

    private void row(LinearLayout rows, TextView help, String name, String value, String description, Runnable click) {
        LinearLayout row = add(rows, box(true), FILL, 46, 6);
        row.setTag(rows.getChildCount() == 1 ? "primary" : name);
        style(row, 0xff121720, 0);
        row.setPadding(dp(16), 0, dp(16), 0);
        row.setFocusable(true);
        add(row, label(name, 16, WHITE), WRAP, FILL, 0);
        TextView text = add(row, label(value, 15, WHITE), 0, FILL, 12);
        text.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
        row.setOnFocusChangeListener((v, focused) -> {
            if (focused) help.setText(name + "\n\n" + description + "\n\nOK   Изменить");
        });
        row.setOnClickListener(v -> {
            click.run();
            render(row.getTag());
        });
    }
}
