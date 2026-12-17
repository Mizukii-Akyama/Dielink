package com.dielink.store;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PICK_APK = 1;
    private static final String INSTALL_ACTION = "com.dielink.store.INSTALL";
    private static final String[] THEMES = {"Как в системе", "Светлая", "Тёмная"};
    private static final String[] SORTS = {"Сначала новые", "Популярные", "По названию"};

    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final List<JSONObject> apps = new ArrayList<>();
    private SharedPreferences prefs;
    private Ui ui;
    private FrameLayout content;
    private LinearLayout navigation;
    private View catalog;
    private EditText search;
    private TextView status;
    private BaseAdapter adapter;
    private int searchNumber;
    private int tab;
    private boolean detailsOpen;

    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
            } else if (code == PackageInstaller.STATUS_SUCCESS) {
                toast("Приложение установлено");
            } else {
                toast("Не установлено: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("dielink", MODE_PRIVATE);
        int theme = prefs.getInt("theme", 0);
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        boolean dark = theme == 2 || (theme == 0 && systemDark);
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(state);
        ui = new Ui(this, dark);
        getWindow().setStatusBarColor(ui.background);
        getWindow().setNavigationBarColor(dark ? ui.background : 0xFF000000);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.background);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        navigation = ui.row();
        navigation.setBackground(ui.shape(ui.surface, 28));
        navigation.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        add(root, navigation, 16, 4, 16, 12);
        setContentView(root);
        catalog = buildCatalog();

        IntentFilter filter = new IntentFilter(INSTALL_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installResult, filter);
        showTab(state == null ? 0 : state.getInt("tab"));
        load();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("tab", tab);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(installResult);
        network.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (detailsOpen || tab != 0) showTab(detailsOpen ? tab : 0);
        else super.onBackPressed();
    }

    // ---------- Навигация ----------

    private void showTab(int index) {
        tab = index;
        detailsOpen = false;
        content.removeAllViews();
        content.addView(index == 0 ? catalog : buildSettings());
        navigation.setVisibility(View.VISIBLE);
        navigation.removeAllViews();
        navItem("Каталог", 0);
        navItem("Настройки", 1);
    }

    private void navItem(String name, int index) {
        TextView item = ui.title(name, 14);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, ui.dp(12), 0, ui.dp(12));
        item.setTextColor(tab == index ? ui.accent : ui.secondary);
        item.setBackground(ui.ripple(tab == index ? ui.tonal : ui.surface, 22));
        item.setOnClickListener(v -> showTab(index));
        navigation.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }

    // ---------- Каталог ----------

    private View buildCatalog() {
        LinearLayout page = ui.column();

        LinearLayout hero = ui.column();
        hero.setBackground(ui.gradient(28));
        hero.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
        hero.addView(ui.title("Dielink", 30));
        ((TextView) hero.getChildAt(0)).setTextColor(0xFFFFFFFF);
        hero.addView(ui.label("Ваш магазин приложений", 14, 0xDDFFFFFF));
        LinearLayout actions = ui.row();
        TextView publish = ui.pill("+ Добавить", false, v -> pickApk());
        TextView refresh = ui.pill("Обновить", false, v -> load());
        add(actions, publish, 0, 0, 8, 0, -2);
        add(actions, refresh, 0, 0, 0, 0, -2);
        add(hero, actions, 0, 14, 0, 0);
        add(page, hero, 16, 12, 16, 0);

        search = new EditText(this);
        search.setHint("Поиск приложений");
        search.setSingleLine(true);
        search.setTextColor(ui.text);
        search.setHintTextColor(ui.secondary);
        search.setBackground(ui.shape(ui.surface, 24));
        search.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14));
        add(page, search, 16, 12, 16, 4);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { load(); }
        });

        status = ui.label("", 14, ui.secondary);
        status.setGravity(Gravity.CENTER);
        add(page, status, 24, 8, 24, 0);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        adapter = new BaseAdapter() {
            public int getCount() { return apps.size(); }
            public Object getItem(int position) { return apps.get(position); }
            public long getItemId(int position) { return position; }
            public View getView(int position, View old, ViewGroup parent) { return card(apps.get(position)); }
        };
        list.setAdapter(adapter);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private View card(JSONObject app) {
        LinearLayout outer = ui.column();
        outer.setPadding(ui.dp(16), ui.dp(5), ui.dp(16), ui.dp(5));
        LinearLayout card = ui.row();
        card.setBackground(ui.ripple(ui.surface, 22));
        card.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
        card.addView(ui.icon(app.optString("name"), 56));
        LinearLayout info = ui.column();
        info.setPadding(ui.dp(14), 0, ui.dp(8), 0);
        TextView name = ui.title(app.optString("name"), 16);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name);
        info.addView(ui.label(author(app), 13, ui.secondary));
        String details = Formatter.formatShortFileSize(this, app.optLong("size"));
        if (prefs.getBoolean("showDownloads", true)) details += "  •  ↓ " + app.optInt("downloads");
        info.addView(ui.label(details, 12, ui.secondary));
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(ui.label("›", 26, ui.accent));
        card.setOnClickListener(v -> showDetails(app));
        outer.addView(card);
        return outer;
    }

    private void load() {
        int number = ++searchNumber;
        String url = server() + "/api/apps?q=" + Uri.encode(search.getText().toString());
        status.setText("Загрузка…");
        status.setVisibility(View.VISIBLE);
        background(() -> {
            try {
                JSONArray json = new JSONArray(readText(open(url)));
                runOnUiThread(() -> {
                    if (number != searchNumber) return; // пришёл ответ на старый запрос
                    apps.clear();
                    for (int i = 0; i < json.length(); i++) apps.add(json.optJSONObject(i));
                    sortApps();
                    adapter.notifyDataSetChanged();
                    status.setText("Пока ничего нет");
                    status.setVisibility(apps.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (number != searchNumber) return;
                    apps.clear();
                    adapter.notifyDataSetChanged();
                    status.setText("Нет связи с сервером.\nПроверьте, что он запущен, и адрес в настройках.");
                    status.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private void sortApps() {
        int sort = prefs.getInt("sort", 0);
        Comparator<JSONObject> order;
        if (sort == 1) order = (a, b) -> b.optInt("downloads") - a.optInt("downloads");
        else if (sort == 2) order = (a, b) -> a.optString("name").compareToIgnoreCase(b.optString("name"));
        else order = (a, b) -> b.optInt("id") - a.optInt("id");
        apps.sort(order);
    }

    // ---------- Страница приложения ----------

    private void showDetails(JSONObject app) {
        detailsOpen = true;
        navigation.setVisibility(View.GONE);
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(24));
        add(page, ui.pill("‹ Назад", false, v -> showTab(tab)), 0, 0, 0, 20, -2);

        LinearLayout header = ui.row();
        header.addView(ui.icon(app.optString("name"), 84));
        LinearLayout names = ui.column();
        names.setPadding(ui.dp(16), 0, 0, 0);
        names.addView(ui.title(app.optString("name"), 22));
        names.addView(ui.label(author(app), 14, ui.accent));
        header.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);

        LinearLayout stats = ui.row();
        stat(stats, app.optString("version"), "версия");
        stat(stats, Formatter.formatShortFileSize(this, app.optLong("size")), "размер");
        stat(stats, String.valueOf(app.optInt("downloads")), "скачиваний");
        add(page, stats, 0, 20, 0, 20);

        TextView install = ui.pill("Установить", true, v -> requestInstall(app));
        install.setBackground(ui.gradient(24));
        install.setTextColor(0xFFFFFFFF);
        page.addView(install, new LinearLayout.LayoutParams(-1, -2));

        add(page, ui.title("Описание", 18), 0, 24, 0, 8);
        String description = app.optString("description");
        page.addView(ui.label(description.isEmpty() ? "Автор не добавил описание." : description, 15, ui.secondary));
        add(page, ui.label("Опубликовано: " + app.optString("created"), 12, ui.secondary), 0, 16, 0, 0);

        if (!prefs.getString("token", "").isEmpty()) {
            add(page, ui.pill("Удалить из магазина", false, v -> confirmDelete(app)), 0, 24, 0, 0);
        }
        content.removeAllViews();
        content.addView(scroll(page));
    }

    private void stat(LinearLayout parent, String value, String caption) {
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER);
        box.setBackground(ui.shape(ui.surface, 18));
        box.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(12));
        TextView top = ui.title(value, 15);
        top.setSingleLine(true);
        top.setEllipsize(TextUtils.TruncateAt.END);
        top.setGravity(Gravity.CENTER);
        box.addView(top);
        box.addView(ui.label(caption, 11, ui.secondary));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(ui.dp(3), 0, ui.dp(3), 0);
        parent.addView(box, params);
    }

    private static String author(JSONObject app) {
        String author = app.optString("author");
        return author.isEmpty() ? "Автор не указан" : author;
    }

    // ---------- Установка ----------

    private void requestInstall(JSONObject app) {
        ConnectivityManager network = getSystemService(ConnectivityManager.class);
        if (prefs.getBoolean("wifiOnly", false) && network.isActiveNetworkMetered()) {
            toast("Скачивание по мобильной сети выключено в настройках");
            return;
        }
        if (!prefs.getBoolean("confirm", true)) {
            install(app.optInt("id"));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Установить «" + app.optString("name") + "»?")
                .setMessage("Устанавливайте только приложения, которым доверяете: магазин не проверяет их на вирусы.")
                .setPositiveButton("Установить", (d, w) -> install(app.optInt("id")))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void install(int id) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Разрешите установку из Dielink и нажмите «Установить» ещё раз");
            openInstallPermission();
            return;
        }
        String url = server() + "/api/apps/" + id + "/download";
        toast("Скачивание…");
        background(() -> {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            int sessionId = installer.createSession(new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            boolean committed = false;
            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                HttpURLConnection c = open(url);
                check(c);
                try (InputStream in = c.getInputStream();
                     OutputStream out = session.openWrite("app.apk", 0, -1)) {
                    copy(in, out);
                    session.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                Intent result = new Intent(INSTALL_ACTION).setPackage(getPackageName());
                session.commit(PendingIntent.getBroadcast(this, sessionId, result, flags).getIntentSender());
                committed = true;
            } finally {
                if (!committed) installer.abandonSession(sessionId);
            }
        });
    }

    private void openInstallPermission() {
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName())));
    }

    // ---------- Удаление (только с ключом владельца) ----------

    private void confirmDelete(JSONObject app) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить «" + app.optString("name") + "»?")
                .setMessage("Приложение и его APK будут удалены из магазина без возможности восстановления.")
                .setPositiveButton("Удалить", (d, w) -> delete(app.optInt("id")))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void delete(int id) {
        String url = server() + "/api/apps/" + id;
        String token = prefs.getString("token", "");
        background(() -> {
            HttpURLConnection c = open(url);
            c.setRequestMethod("DELETE");
            c.setRequestProperty("X-Token", token);
            readText(c);
            runOnUiThread(() -> {
                toast("Удалено");
                showTab(0);
                load();
            });
        });
    }

    // ---------- Добавление приложения ----------

    private void pickApk() {
        if (prefs.getString("token", "").isEmpty()) {
            toast("Публиковать может только владелец: укажите ключ в настройках");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.android.package-archive");
        startActivityForResult(intent, PICK_APK);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_APK && result == RESULT_OK && data != null) showUploadForm(data.getData());
    }

    private void showUploadForm(Uri file) {
        LinearLayout form = dialogColumn();
        EditText name = field(form, "Название *", "");
        EditText version = field(form, "Версия *", "1.0");
        EditText author = field(form, "Автор", "");
        EditText description = field(form, "Описание", "");
        description.setSingleLine(false);
        new AlertDialog.Builder(this)
                .setTitle("Новое приложение")
                .setView(scroll(form))
                .setPositiveButton("Опубликовать", (d, w) -> upload(file,
                        "name=" + encode(name) + "&version=" + encode(version)
                                + "&author=" + encode(author) + "&description=" + encode(description)))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void upload(Uri file, String query) {
        String url = server() + "/api/apps?" + query;
        String token = prefs.getString("token", "");
        toast("Загрузка на сервер…");
        background(() -> {
            long size = -1;
            try (Cursor cursor = getContentResolver().query(file,
                    new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) size = cursor.getLong(0);
            }
            if (size <= 0) throw new IOException("Не удалось определить размер файла");
            HttpURLConnection c = open(url);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("X-Token", token);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setFixedLengthStreamingMode(size);
            try (InputStream in = getContentResolver().openInputStream(file);
                 OutputStream out = c.getOutputStream()) {
                copy(in, out);
            }
            readText(c);
            runOnUiThread(() -> {
                toast("Опубликовано");
                load();
            });
        });
    }

    // ---------- Настройки ----------

    private View buildSettings() {
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        page.addView(ui.title("Настройки", 28));

        section(page, "Внешний вид");
        choice(page, "Тема", "theme", THEMES, this::recreate);
        choice(page, "Порядок в каталоге", "sort", SORTS, () -> {
            sortApps();
            adapter.notifyDataSetChanged();
            showTab(1);
        });
        toggle(page, "Показывать число скачиваний", "showDownloads", true);

        section(page, "Установка");
        toggle(page, "Спрашивать перед установкой", "confirm", true);
        toggle(page, "Не скачивать по мобильной сети", "wifiOnly", false);
        item(page, "Разрешение на установку",
                getPackageManager().canRequestPackageInstalls() ? "Выдано" : "Не выдано",
                this::openInstallPermission);

        section(page, "Подключение");
        item(page, "Адрес сервера", server(), () -> edit("Адрес сервера", "server", server(), false));
        item(page, "Ключ владельца",
                prefs.getString("token", "").isEmpty() ? "Не задан" : "Задан",
                () -> edit("Ключ владельца", "token", prefs.getString("token", ""), true));
        item(page, "Проверить связь", "Запросить каталог у сервера", this::testConnection);

        section(page, "О приложении");
        item(page, "Dielink", "Версия 2.0", () -> { });
        return scroll(page);
    }

    private void section(LinearLayout page, String name) {
        TextView title = ui.title(name, 14);
        title.setTextColor(ui.accent);
        add(page, title, 6, 20, 0, 4);
    }

    private void item(LinearLayout page, String name, String value, Runnable action) {
        LinearLayout box = ui.column();
        box.setBackground(ui.ripple(ui.surface, 18));
        box.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));
        box.addView(ui.title(name, 15));
        box.addView(ui.label(value, 13, ui.secondary));
        box.setOnClickListener(v -> action.run());
        add(page, box, 0, 4, 0, 4);
    }

    private void toggle(LinearLayout page, String name, String key, boolean initial) {
        Switch view = new Switch(this);
        view.setText(name);
        view.setTextSize(15);
        view.setTextColor(ui.text);
        view.setBackground(ui.shape(ui.surface, 18));
        view.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        view.setChecked(prefs.getBoolean(key, initial));
        view.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean(key, checked).apply();
            adapter.notifyDataSetChanged();
        });
        add(page, view, 0, 4, 0, 4);
    }

    private void choice(LinearLayout page, String name, String key, String[] options, Runnable after) {
        item(page, name, options[prefs.getInt(key, 0)], () -> new AlertDialog.Builder(this)
                .setTitle(name)
                .setSingleChoiceItems(options, prefs.getInt(key, 0), (dialog, which) -> {
                    prefs.edit().putInt(key, which).apply();
                    dialog.dismiss();
                    after.run();
                })
                .show());
    }

    private void edit(String name, String key, String current, boolean secret) {
        LinearLayout form = dialogColumn();
        EditText input = field(form, name, current);
        if (secret) input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setView(form)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String value = input.getText().toString().trim();
                    if (key.equals("server")) {
                        value = value.replaceAll("/+$", "");
                        if (!value.isEmpty() && !value.contains("://")) value = "http://" + value;
                    }
                    prefs.edit().putString(key, value).apply();
                    showTab(1);
                    load();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void testConnection() {
        String url = server() + "/api/apps";
        background(() -> {
            int count = new JSONArray(readText(open(url))).length();
            runOnUiThread(() -> toast("Связь есть. Приложений в магазине: " + count));
        });
    }

    private String server() {
        String value = prefs.getString("server", "");
        return value.isEmpty() ? "https://simple-bison-5973.a.tuna.free" : value;
    }

    // ---------- Вспомогательное ----------

    private interface Task {
        void run() throws Exception;
    }

    private void background(Task task) {
        network.execute(() -> {
            try {
                task.run();
            } catch (Exception e) {
                runOnUiThread(() -> toast("Ошибка: " + e.getMessage()));
            }
        });
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(60000);
        return c;
    }

    private static void check(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 300) {
            String message = "код " + code;
            try (InputStream in = c.getErrorStream()) {
                if (in != null) message = new JSONObject(text(in)).optString("error", message);
            } catch (org.json.JSONException ignored) { }
            throw new IOException(message);
        }
    }

    private static String readText(HttpURLConnection c) throws IOException {
        check(c);
        try (InputStream in = c.getInputStream()) {
            return text(in);
        }
    }

    private static String text(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(in, out);
        return out.toString("UTF-8");
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536];
        for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
    }

    private static String encode(EditText field) {
        return Uri.encode(field.getText().toString().trim());
    }

    private void add(LinearLayout parent, View child, int left, int top, int right, int bottom) {
        add(parent, child, left, top, right, bottom, -1);
    }

    private void add(LinearLayout parent, View child, int left, int top, int right, int bottom, int width) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        params.setMargins(ui.dp(left), ui.dp(top), ui.dp(right), ui.dp(bottom));
        parent.addView(child, params);
    }

    private LinearLayout dialogColumn() {
        LinearLayout layout = ui.column();
        layout.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));
        return layout;
    }

    private ScrollView scroll(View child) {
        ScrollView view = new ScrollView(this);
        view.addView(child);
        return view;
    }

    private EditText field(LinearLayout parent, String hint, String value) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setText(value);
        parent.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
                }
