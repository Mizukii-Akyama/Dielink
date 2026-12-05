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
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PICK_APK = 1;
    private static final String INSTALL_ACTION = "com.dielink.store.INSTALL";

    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final List<JSONObject> apps = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private EditText search;
    private TextView status;
    private SharedPreferences prefs;
    private int searchNumber;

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
        super.onCreate(state);
        prefs = getSharedPreferences("dielink", MODE_PRIVATE);

        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        search = field(root, "Поиск приложений", "");
        LinearLayout buttons = new LinearLayout(this);
        button(buttons, "Добавить", this::pickApk);
        button(buttons, "Обновить", this::load);
        button(buttons, "Настройки", this::showSettings);
        root.addView(buttons);
        status = new TextView(this);
        root.addView(status);
        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> showApp(apps.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { load(); }
        });

        IntentFilter filter = new IntentFilter(INSTALL_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installResult, filter);
        load();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(installResult);
        network.shutdown();
        super.onDestroy();
    }

    // ---------- Каталог ----------

    private void load() {
        int number = ++searchNumber;
        String url = server() + "/api/apps?q=" + Uri.encode(search.getText().toString());
        status.setText("Загрузка…");
        background(() -> {
            HttpURLConnection c = open(url);
            JSONArray json = new JSONArray(readText(c));
            runOnUiThread(() -> {
                if (number != searchNumber) return; // пришёл ответ на старый запрос
                apps.clear();
                adapter.clear();
                for (int i = 0; i < json.length(); i++) {
                    JSONObject app = json.optJSONObject(i);
                    apps.add(app);
                    adapter.add(app.optString("name") + "  " + app.optString("version")
                            + "\n" + app.optString("author"));
                }
                status.setText(apps.isEmpty() ? "Ничего не найдено" : "");
            });
        });
    }

    private void showApp(JSONObject app) {
        String text = "Версия: " + app.optString("version")
                + "\nАвтор: " + app.optString("author")
                + "\nРазмер: " + android.text.format.Formatter.formatFileSize(this, app.optLong("size"))
                + "\nСкачиваний: " + app.optInt("downloads")
                + "\n\n" + app.optString("description");
        AlertDialog.Builder dialog = new AlertDialog.Builder(this);
        if (!prefs.getString("token", "").isEmpty()) {
            dialog.setNeutralButton("Удалить", (d, w) -> confirmDelete(app));
        }
        dialog.setTitle(app.optString("name"))
                .setMessage(text)
                .setPositiveButton("Установить", (d, w) -> install(app.optInt("id")))
                .setNegativeButton("Закрыть", null)
                .show();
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
                load();
            });
        });
    }

    // ---------- Установка ----------

    private void install(int id) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Разрешите установку из Dielink и нажмите «Установить» ещё раз");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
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

    // ---------- Добавление приложения ----------

    private void pickApk() {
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
        LinearLayout form = column();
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

    private void showSettings() {
        LinearLayout form = column();
        EditText address = field(form, "Адрес сервера", server());
        EditText token = field(form, "Ключ загрузки", prefs.getString("token", ""));
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Настройки")
                .setView(scroll(form))
                .setPositiveButton("Сохранить", (d, w) -> {
                    String value = address.getText().toString().trim().replaceAll("/+$", "");
                    if (!value.isEmpty() && !value.contains("://")) value = "http://" + value;
                    prefs.edit().putString("server", value)
                            .putString("token", token.getText().toString().trim()).apply();
                    load();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private String server() {
        String value = prefs.getString("server", "");
        return value.isEmpty() ? "http://10.0.2.2:8000" : value; // 10.0.2.2 — компьютер из эмулятора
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
                runOnUiThread(() -> {
                    status.setText("Ошибка: " + e.getMessage());
                    toast("Ошибка: " + e.getMessage());
                });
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

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        return layout;
    }

    private ScrollView scroll(LinearLayout content) {
        ScrollView view = new ScrollView(this);
        view.addView(content);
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

    private void button(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(v -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
