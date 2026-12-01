package com.codepdbh.cbfdrecomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The start screen: pick the ROM, turn mods on and off, and play (GameActivity).
 *
 * Everything lives in ConkerRecompiled/ at the root of the shared storage
 * (/storage/emulated/0): the ROM, mods, saves, settings, and the game's menus' assets.
 * Reading and writing it takes "All files access", which this asks for first.
 */
public class MainActivity extends Activity {
    private static final String TAG = "ConkerRecomp";
    private static final int PICK_ROM = 1, PICK_MODS = 2;
    // GameActivity asks for a save copy (SaveSlots) to be restored and the game started again.
    static final String EXTRA_RESTORE_SLOT = "restore_slot";
    // For EXTRA_RESTORE_SLOT: start the game again without restoring a copy.
    static final int RESTART_ONLY = -1;
    // The ROM the game keeps once it has checked it (librecomp's stored_filename()).
    private static final String STORED_ROM = "conker.n64.us.1.0.z64";

    private TextView romStatus;
    private Button play, romButton, modsButton;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        romStatus = findViewById(R.id.rom_status);
        play = findViewById(R.id.play);
        romButton = findViewById(R.id.rom);
        modsButton = findViewById(R.id.mods);
        play.setOnClickListener(v -> startGame());
        romButton.setOnClickListener(v -> pickRom());
        modsButton.setOnClickListener(v -> showMods());
        findViewById(R.id.settings).setOnClickListener(v ->
            startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.report).setOnClickListener(v -> sendReport());
        if (!android.os.Process.is64Bit()) {
            // The 32-bit build: an alpha, and without mods (the runtime can't load them there).
            modsButton.setVisibility(View.GONE);
            TextView hint = findViewById(R.id.hint);
            hint.setText("Versión de 32 bits (ALPHA): sin probar, puede ir lenta o cerrarse. "
                + "Los mods no están disponibles. Si tu teléfono es de 64 bits, usa la versión arm64-v8a.");
            hint.setTextColor(0xFFF08A24);
            offer64BitBuild();
        }
        restoreIfAsked(getIntent());
    }

    /** The 32-bit build on a phone that runs the 64-bit one, the build that's tested: once per version. */
    private void offer64BitBuild() {
        if (android.os.Build.SUPPORTED_64_BIT_ABIS.length == 0) {
            return;
        }
        android.content.SharedPreferences prefs = getSharedPreferences("notices", MODE_PRIVATE);
        String version = GameLog.version(this);
        if (version.equals(prefs.getString("offered_64_bit", ""))) {
            return;
        }
        prefs.edit().putString("offered_64_bit", version).apply();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Tu teléfono es de 64 bits")
            .setMessage("Instalaste la versión de 32 bits, una ALPHA que puede no abrir o cerrarse. Descarga la "
                + "versión arm64-v8a: tiene mods y drivers de GPU, y se instala encima sin perder tus partidas.")
            .setPositiveButton("Ir a las descargas", (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/codepdbh/CBFD-Recompiled-Android-Evolved/releases/latest"))))
            .setNegativeButton("Ahora no", null)
            .show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        restoreIfAsked(intent);
    }

    /** Once the game's process has ended (it would write its own save), the copy, and play. */
    private void restoreIfAsked(Intent intent) {
        int slot = intent != null ? intent.getIntExtra(EXTRA_RESTORE_SLOT, 0) : 0;
        if (slot == 0) {
            return;
        }
        intent.removeExtra(EXTRA_RESTORE_SLOT);
        busy = true;
        setButtonsEnabled(false);
        romStatus.setText(slot > 0 ? "Cargando la copia " + slot + "…" : "Reiniciando el juego…");
        new Thread(() -> {
            android.app.ActivityManager manager = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            String gameProcess = getPackageName() + ":game";
            for (int i = 0; i < 50; i++) {
                boolean running = false;
                List<android.app.ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
                if (processes != null) {
                    for (android.app.ActivityManager.RunningAppProcessInfo process : processes) {
                        running |= gameProcess.equals(process.processName);
                    }
                }
                if (!running) {
                    break;
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    break;
                }
            }
            String error = null;
            if (slot > 0) {
                try {
                    SaveSlots.restore(slot);
                } catch (IOException e) {
                    error = "No se pudo cargar la copia: " + e.getMessage();
                }
            }
            String message = error;
            runOnUiThread(() -> {
                busy = false;
                updateRomStatus();
                if (message != null) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                } else {
                    if (slot > 0) {
                        Toast.makeText(this, "Copia " + slot + " cargada: elige tu partida en el menú del juego.",
                            Toast.LENGTH_LONG).show();
                    }
                    startGame();
                }
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (!Environment.isExternalStorageManager()) {
            askForStorage();
            return;
        }
        try {
            prepareFolder(gameFolder());
        } catch (IOException e) {
            Log.e(TAG, "Couldn't prepare " + gameFolder(), e);
            romStatus.setText("No se pudo preparar " + gameFolder() + ": " + e.getMessage());
        }
        updateRomStatus();
        offerSystemDriverAfterFailure();
    }

    /** If the last game failed with a custom GPU driver, offer the system's back (once per game). */
    private void offerSystemDriverAfterFailure() {
        GpuDrivers.Driver driver = GpuDrivers.selected(this);
        String log = driver != null ? GameLog.read(8 << 20) : null;
        if (log == null || !GpuDrivers.failedWith(this, driver, log)) {
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("El driver de GPU falló")
            .setMessage("La última partida con el driver " + driver.name + " no funcionó bien (la GPU dejó de "
                + "responder o no pudo mostrar la imagen). ¿Volver al driver del sistema?")
            .setPositiveButton("Usar el del sistema", (d, w) -> GpuDrivers.select(this, ""))
            .setNegativeButton("Mantenerlo", null)
            .show();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    private void hideSystemBars() {
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.hide(WindowInsets.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    static File gameFolder() {
        return new File(Environment.getExternalStorageDirectory(), "ConkerRecompiled");
    }

    // Storage permission.

    private void askForStorage() {
        romStatus.setText("Falta el permiso de archivos.");
        setButtonsEnabled(false);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Permiso de archivos")
            .setMessage("El juego guarda la ROM, los mods y las partidas en la carpeta ConkerRecompiled "
                + "de tu memoria interna. Activa \"Permitir acceso a todos los archivos\" en la siguiente pantalla.")
            .setCancelable(false)
            .setPositiveButton("Continuar", (d, w) -> startActivity(new Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))))
            .show();
    }

    // The game's folder.

    /**
     * The game's menus (RecompFrontend) load assets/ from the folder the game runs in, and
     * keep their data there when it holds portable.txt. The assets are copied again whenever
     * the app is installed or updated.
     */
    private void prepareFolder(File folder) throws IOException {
        new File(folder, "mods").mkdirs();
        SettingsActivity.writeDefaults();
        File portable = new File(folder, "portable.txt");
        if (!portable.exists() && !portable.createNewFile()) {
            throw new IOException("can't create " + portable);
        }

        // The ROM picked here is kept by the game as STORED_ROM the first time it runs:
        // once it has been, the copy picked here only takes space.
        File rom = new File(folder, "rom.z64");
        File stored = new File(folder, STORED_ROM);
        if (rom.isFile() && stored.isFile() && stored.lastModified() >= rom.lastModified()
                && stored.length() == rom.length()) {
            rom.delete();
        }

        String version;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = info.versionName + " " + info.lastUpdateTime;
        } catch (Exception e) {
            version = "";
        }
        File assets = new File(folder, "assets");
        File stamp = new File(assets, ".version");
        if (stamp.isFile() && version.equals(readText(stamp))) {
            return;
        }
        copyAssets(getAssets(), "", assets);
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(version.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copyAssets(AssetManager manager, String path, File target) throws IOException {
        String[] children = manager.list(path);
        if (children != null && children.length > 0) {
            target.mkdirs();
            for (String child : children) {
                // The APK's own asset folders, not the menus'.
                if (path.isEmpty() && (child.equals("images") || child.equals("webkit") || child.equals("geoid_map"))) {
                    continue;
                }
                copyAssets(manager, path.isEmpty() ? child : path + "/" + child, new File(target, child));
            }
            return;
        }
        try (InputStream in = manager.open(path); OutputStream out = new FileOutputStream(target)) {
            copy(in, out);
        }
    }

    // The ROM.

    private boolean hasRom() {
        File folder = gameFolder();
        return new File(folder, STORED_ROM).isFile() || new File(folder, "rom.z64").isFile();
    }

    private void updateRomStatus() {
        boolean rom = hasRom();
        romStatus.setText(rom ? "ROM lista ✓" : "Elige tu ROM de Conker's Bad Fur Day (USA) para empezar.");
        romButton.setText(rom ? "Cambiar ROM" : "Elegir ROM");
        setButtonsEnabled(true);
        play.setEnabled(rom);
    }

    private void setButtonsEnabled(boolean enabled) {
        play.setEnabled(enabled && !busy);
        romButton.setEnabled(enabled && !busy);
        modsButton.setEnabled(enabled && !busy);
    }

    private void pickRom() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, PICK_ROM);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == PICK_ROM && data.getData() != null) {
            importRom(data.getData());
        }
        else if (requestCode == PICK_MODS) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            }
            else if (data.getData() != null) {
                uris.add(data.getData());
            }
            importMods(uris);
        }
    }

    /** Copies the picked ROM to the folder as rom.z64, after a look at its header. */
    private void importRom(Uri uri) {
        busy = true;
        setButtonsEnabled(false);
        romStatus.setText("Copiando la ROM…");
        new Thread(() -> {
            String error = null;
            File target = new File(gameFolder(), "rom.z64");
            File partial = new File(gameFolder(), "rom.z64.part");
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("no se pudo abrir");
                }
                byte[] header = new byte[4];
                if (in.read(header) != 4 || !isN64Header(header)) {
                    error = "Ese archivo no es una ROM de N64.";
                }
                else {
                    try (OutputStream out = new FileOutputStream(partial)) {
                        out.write(header);
                        copy(in, out);
                    }
                    target.delete();
                    if (!partial.renameTo(target)) {
                        throw new IOException("no se pudo guardar");
                    }
                    // The game checks it and keeps it on its next start.
                    new File(gameFolder(), STORED_ROM).delete();
                }
            } catch (IOException e) {
                error = "No se pudo copiar la ROM: " + e.getMessage();
            }
            partial.delete();
            String message = error;
            runOnUiThread(() -> {
                busy = false;
                updateRomStatus();
                if (message != null) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    /** The first word of a ROM in any of the N64's byte orders (.z64, .v64, .n64). */
    private static boolean isN64Header(byte[] b) {
        int word = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
        return word == 0x80371240 || word == 0x37804012 || word == 0x40123780;
    }

    // Mods.

    private static final class ModInfo {
        String id, name, description;
        File file;
    }

    private List<ModInfo> listMods() {
        List<ModInfo> mods = new ArrayList<>();
        // Code mods and texture packs, including GLideN64 caches converted on startup.
        File[] files = new File(gameFolder(), "mods").listFiles((dir, name) -> isModFile(name));
        if (files == null) {
            return mods;
        }
        Arrays.sort(files);
        for (File file : files) {
            ModInfo mod = new ModInfo();
            mod.file = file;
            mod.id = file.getName().substring(0, file.getName().lastIndexOf('.'));
            mod.name = mod.id;
            if (isGliden64Pack(file.getName())) {
                // The converter derives this id from the UTF-8 bytes of the pack's name.
                mod.id = new String(mod.id.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)
                    .replaceAll("[^A-Za-z0-9]", "_");
                mod.description = "Pack de texturas de GLideN64";
                mods.add(mod);
                continue;
            }
            mod.description = file.getName().endsWith(".rtz") ? "Pack de texturas" : "";
            try (ZipFile zip = new ZipFile(file)) {
                ZipEntry entry = zip.getEntry("mod.json");
                if (entry != null) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        JSONObject json = new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                        mod.id = json.optString("id", mod.id);
                        mod.name = json.optString("display_name", mod.name);
                        mod.description = json.optString("short_description", json.optString("description", ""));
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Couldn't read " + file, e);
            }
            mods.add(mod);
        }
        return mods;
    }

    private static boolean isModFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".nrm") || lower.endsWith(".rtz") || isGliden64Pack(name);
    }

    private static boolean isGliden64Pack(String name) {
        return name.endsWith(".htc") || name.endsWith(".hts");
    }

    private File modsConfig() {
        return new File(gameFolder(), "mods.json");
    }

    private Set<String> readEnabledMods() {
        Set<String> enabled = new LinkedHashSet<>();
        try {
            String text = readText(modsConfig());
            if (text != null) {
                JSONArray list = new JSONObject(text).optJSONArray("enabled_mods");
                for (int i = 0; list != null && i < list.length(); i++) {
                    enabled.add(list.getString(i));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Couldn't read mods.json", e);
        }
        return enabled;
    }

    /** Writes the enabled mods into mods.json, keeping the rest of what the game keeps there. */
    private void writeEnabledMods(Set<String> enabled) {
        try {
            String text = readText(modsConfig());
            JSONObject json = text != null ? new JSONObject(text) : new JSONObject();
            json.put("enabled_mods", new JSONArray(enabled));
            if (!json.has("mod_order")) {
                json.put("mod_order", new JSONArray());
            }
            try (OutputStream out = new FileOutputStream(modsConfig())) {
                out.write(json.toString(4).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo guardar mods.json: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showMods() {
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(pad, pad / 2, pad, pad / 2);

        List<ModInfo> mods = listMods();
        Set<String> enabled = readEnabledMods();
        if (mods.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No hay mods todavía. Añade mods (.nrm) o packs de texturas (.rtz, .htc, .hts) con el botón "
                + "de abajo, o cópialos a ConkerRecompiled/mods.");
            empty.setTextColor(Color.LTGRAY);
            list.addView(empty);
        }
        for (ModInfo mod : mods) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, pad / 2, 0, pad / 2);
            Switch toggle = new Switch(this);
            toggle.setText(mod.name);
            toggle.setTextSize(17);
            toggle.setChecked(enabled.contains(mod.id));
            toggle.setOnCheckedChangeListener((button, checked) -> {
                if (checked) {
                    enabled.add(mod.id);
                } else {
                    enabled.remove(mod.id);
                }
                writeEnabledMods(enabled);
            });
            row.addView(toggle);
            if (!mod.description.isEmpty()) {
                TextView description = new TextView(this);
                description.setText(mod.description);
                description.setTextColor(Color.GRAY);
                description.setTextSize(13);
                row.addView(description);
            }
            list.addView(row);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);

        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Mods")
            .setView(scroll)
            .setPositiveButton("Listo", null)
            .setNeutralButton("Añadir", (d, w) -> pickMods())
            .create();
        dialog.show();
    }

    private void pickMods() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, PICK_MODS);
    }

    /** Copies the picked mods and texture packs into mods/ and turns them on. */
    private void importMods(List<Uri> uris) {
        busy = true;
        setButtonsEnabled(false);
        new Thread(() -> {
            Set<String> added = new LinkedHashSet<>();
            List<String> failed = new ArrayList<>();
            File modsFolder = new File(gameFolder(), "mods");
            for (Uri uri : uris) {
                String name = displayName(uri);
                int extension = name == null ? -1 : name.lastIndexOf('.');
                if (extension <= 0 || !new File(name).getName().equals(name)) {
                    failed.add(name != null ? name : uri.toString());
                    continue;
                }
                name = name.substring(0, extension) + name.substring(extension).toLowerCase(Locale.ROOT);
                if (!isModFile(name)) {
                    failed.add(name);
                    continue;
                }
                File temp = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("No se pudo abrir el archivo");
                    }
                    temp = File.createTempFile(".import-", ".tmp", modsFolder);
                    try (OutputStream out = new FileOutputStream(temp)) {
                        copy(in, out);
                    }
                    Files.move(temp.toPath(), new File(modsFolder, name).toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    added.add(name);
                } catch (IOException e) {
                    failed.add(name);
                } finally {
                    if (temp != null) {
                        temp.delete();
                    }
                }
            }
            int count = added.size();
            runOnUiThread(() -> {
                busy = false;
                updateRomStatus();
                // New mods start on.
                Set<String> enabled = readEnabledMods();
                for (ModInfo mod : listMods()) {
                    if (added.contains(mod.file.getName())) {
                        enabled.add(mod.id);
                    }
                }
                writeEnabledMods(enabled);
                String message = count + (count == 1 ? " mod añadido" : " mods añadidos");
                if (!failed.isEmpty()) {
                    message += ". No se pudieron añadir: " + String.join(", ", failed);
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                showMods();
            });
        }).start();
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (Exception e) {
            Log.w(TAG, "Couldn't name " + uri, e);
        }
        return null;
    }

    // Playing.

    private void startGame() {
        if (!hasRom()) {
            pickRom();
            return;
        }
        // A game left from before (one that didn't wind down, such as after Back) would be
        // reused, and hang: the game only starts once per process.
        endGameProcess();
        startActivity(new Intent(this, GameActivity.class));
    }

    private void endGameProcess() {
        android.app.ActivityManager manager = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        List<android.app.ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes == null) {
            return;
        }
        String gameProcess = getPackageName() + ":game";
        for (android.app.ActivityManager.RunningAppProcessInfo process : processes) {
            if (gameProcess.equals(process.processName)) {
                android.os.Process.killProcess(process.pid);
                // Give the system a moment to notice it's gone before starting a new one.
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    // Where reports go: the developer's email, or the fork's GitHub issues.
    private static final String REPORT_EMAIL = "danielbatuani@gmail.com";
    private static final String REPORT_ISSUES = "https://github.com/codepdbh/CBFD-Recompiled-Android-Evolved/issues/new";

    /** Sends the last game's log (GameLog): by email, as a GitHub issue, or with any app. */
    private void sendReport() {
        String log = GameLog.read(60000);
        if (log == null) {
            Toast.makeText(this, "Todavía no hay informe: juega una vez y vuelve aquí.", Toast.LENGTH_LONG).show();
            return;
        }
        // A log from before an update says nothing about the version installed now.
        String logVersion = GameLog.versionOf(log);
        String installed = GameLog.version(this);
        if (logVersion != null && !logVersion.equals(installed)) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Informe de una versión anterior")
                .setMessage("El último informe es de la versión " + logVersion + ", y tienes instalada la "
                    + installed + ". Juega una vez con esta versión y envía ese informe: el antiguo ya no sirve.")
                .setPositiveButton("Jugar", (d, w) -> startGame())
                .setNegativeButton("Cancelar", null)
                .show();
            return;
        }
        String version = logVersion != null ? logVersion : installed;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Enviar el informe")
            .setMessage("El informe dice qué teléfono tienes y qué pasó en el último juego. "
                + "No incluye tu ROM ni tus partidas.")
            .setPositiveButton("Por correo", (d, w) -> sendReportByEmail(log, version))
            .setNeutralButton("Issue en GitHub", (d, w) -> sendReportToGitHub(log, version))
            .setNegativeButton("Otra app", (d, w) -> {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_SUBJECT, reportTitle(version));
                intent.putExtra(Intent.EXTRA_TEXT, log);
                startActivity(Intent.createChooser(intent, "Enviar el informe"));
            })
            .show();
    }

    /** The version first, so reports from old versions are told apart at a glance. */
    private String reportTitle(String version) {
        return "[v" + version + "] Informe de Conker Recompiled: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
            + " (" + android.os.Build.SOC_MODEL + ")";
    }

    private void sendReportByEmail(String log, String version) {
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
        intent.putExtra(Intent.EXTRA_EMAIL, new String[] { REPORT_EMAIL });
        intent.putExtra(Intent.EXTRA_SUBJECT, reportTitle(version));
        intent.putExtra(Intent.EXTRA_TEXT, "Qué pasó (cuéntalo aquí):\n\n\n--- Informe ---\n" + log);
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "No hay una app de correo. Escribe a " + REPORT_EMAIL, Toast.LENGTH_LONG).show();
        }
    }

    /** A GitHub issue that opens already holding the log's useful part; all of it is on the clipboard. */
    private void sendReportToGitHub(String log, String version) {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Informe", log));
        String body = ReportText.issueBody(log);
        Uri uri = Uri.parse(REPORT_ISSUES).buildUpon()
            .appendQueryParameter("title", reportTitle(version))
            .appendQueryParameter("body", body)
            .build();
        Toast.makeText(this, "El informe ya va en el issue: cuenta qué pasó y envíalo.", Toast.LENGTH_LONG).show();
        startActivity(new Intent(Intent.ACTION_VIEW, uri));
    }

    // Helpers.

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[1 << 16];
        int count;
        while ((count = in.read(buffer)) > 0) {
            out.write(buffer, 0, count);
        }
    }

    private static String readText(File file) {
        if (!file.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
