package id.vpsku;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.StatFs;
import android.util.Base64;

import org.json.JSONObject;
import org.tukaani.xz.XZInputStream;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Mesin VPSKu: Debian proot, layanan, bot. Semua tulisan sendiri (clean-room). */
public final class Engine {
    private Engine() {}

    public interface LogListener { void onLog(String tag, String line); }
    public interface ProgressListener { void onProgress(String tahap, int persen); }
    public interface DoneListener { void onDone(boolean ok, String pesan); }

    private static Context app;
    private static SharedPreferences prefs;
    private static final ExecutorService heavy = Executors.newSingleThreadExecutor();
    private static volatile String busyJob = null;
    private static final List<LogListener> listeners = new CopyOnWriteArrayList<>();
    private static final Map<String, Deque<String>> logBuffer = new HashMap<>();
    private static final Map<String, Process> longProcs = new HashMap<>();
    private static final Map<String, Integer> restarts = new HashMap<>();
    private static final Map<String, Long> startedAt = new HashMap<>();
    public static volatile String pairingCode = null;
    public static volatile String botBackupPasswordMem = null; // hanya memori, tidak disimpan
    public static volatile long serverStartedAt = 0;

    public static final String[] SERVICES = {"web", "db", "ssh", "bot"};
    public static String serviceLabel(String s) {
        switch (s) {
            case "web": return "Web nginx + PHP";
            case "db": return "MariaDB";
            case "ssh": return "SSH";
            case "bot": return "Bot WhatsApp";
            default: return s;
        }
    }
    public static int servicePort(String s) {
        switch (s) {
            case "web": return 8080;
            case "db": return 3306;
            case "ssh": return 2222;
            default: return 0;
        }
    }

    public static void init(Context ctx) {
        app = ctx.getApplicationContext();
        prefs = app.getSharedPreferences("vpsku", Context.MODE_PRIVATE);
    }
    public static Context ctx() { return app; }
    public static SharedPreferences prefs() { return prefs; }

    // ---------- path ----------
    public static File files() { return app.getFilesDir(); }
    public static File rootfs() { return new File(files(), "debian"); }
    public static File rootfsTmp() { return new File(files(), "debian.tmp"); }
    public static File botHome() { return new File(files(), "bot-home"); }
    public static File nativeDir() { return new File(files(), "native"); }
    public static File rootfsCache() { return new File(app.getCacheDir(), "rootfs.tar.xz"); }
    public static boolean rootfsInstalled() {
        return new File(rootfs(), "bin/bash").exists() && new File(rootfs(), "etc/debian_version").exists();
    }
    public static String abi() {
        for (String a : Build.SUPPORTED_ABIS) {
            if (a.equals("arm64-v8a")) return "arm64-v8a";
            if (a.equals("armeabi-v7a")) return "armeabi-v7a";
        }
        return "armeabi-v7a";
    }
    public static String rootfsArch() { return abi().equals("arm64-v8a") ? "arm64" : "armhf"; }

    // ---------- log ----------
    public static void addLogListener(LogListener l) { listeners.add(l); }
    public static void removeLogListener(LogListener l) { listeners.remove(l); }
    public static void log(String tag, String line) {
        if (line == null) return;
        String clean = line.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", "");
        synchronized (logBuffer) {
            Deque<String> d = logBuffer.computeIfAbsent(tag, k -> new ArrayDeque<>());
            d.addLast(clean);
            while (d.size() > 500) d.pollFirst();
        }
        for (LogListener l : listeners) l.onLog(tag, clean);
    }
    public static List<String> logSnapshot(String tag) {
        synchronized (logBuffer) {
            Deque<String> d = logBuffer.get(tag);
            return d == null ? new ArrayList<>() : new ArrayList<>(d);
        }
    }
    public static void clearLog(String tag) {
        synchronized (logBuffer) { logBuffer.remove(tag); }
    }

    // ---------- antrian pekerjaan berat ----------
    public static boolean isBusy() { return busyJob != null; }
    public static String busyJob() { return busyJob; }
    public static Future<?> runJob(String name, Runnable r) {
        return heavy.submit(() -> {
            busyJob = name;
            try { r.run(); } catch (Throwable t) { log("sistem", "Pekerjaan " + name + " gagal: " + t); }
            finally { busyJob = null; }
        });
    }

    // ---------- native proot ----------
    public static synchronized void ensureNative() throws IOException {
        File dir = nativeDir();
        if (!dir.exists()) dir.mkdirs();
        String[] libs = {"libtalloc.so.2", "libandroid-shmem.so"};
        for (String lib : libs) {
            File out = new File(dir, lib);
            if (out.exists() && out.length() > 0) continue;
            try (InputStream in = app.getAssets().open("native/" + abi() + "/" + lib);
                 OutputStream os = new FileOutputStream(out)) {
                copy(in, os);
            }
            out.setExecutable(true, false);
            out.setReadable(true, false);
        }
        new File(app.getCacheDir(), "proot-tmp").mkdirs();
        new File(app.getCacheDir(), "tmp").mkdirs();
        botHome().mkdirs();
    }

    private static List<String> prootCommand(String shellCmd) {
        String nativeLib = app.getApplicationInfo().nativeLibraryDir;
        List<String> c = new ArrayList<>();
        c.add(nativeLib + "/libproot.so");
        c.add("--link2symlink");
        c.add("--sysvipc");
        c.add("-0");
        c.add("-r"); c.add(rootfs().getAbsolutePath());
        c.add("-w"); c.add("/root");
        c.add("-b"); c.add("/dev");
        c.add("-b"); c.add("/proc");
        c.add("-b"); c.add("/sys");
        c.add("-b"); c.add(new File(app.getCacheDir(), "tmp").getAbsolutePath() + ":/dev/shm");
        c.add("-b"); c.add(botHome().getAbsolutePath() + ":/root/vpsku-bot");
        c.add("/bin/bash");
        c.add("-lc");
        c.add(shellCmd);
        return c;
    }

    private static ProcessBuilder prootBuilder(String shellCmd, Map<String, String> extraEnv) throws IOException {
        ensureNative();
        ProcessBuilder pb = new ProcessBuilder(prootCommand(shellCmd));
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        String nativeLib = app.getApplicationInfo().nativeLibraryDir;
        env.put("PROOT_LOADER", nativeLib + "/libproot-loader.so");
        env.put("PROOT_NO_SECCOMP", "1");
        env.put("PROOT_TMP_DIR", new File(app.getCacheDir(), "proot-tmp").getAbsolutePath());
        env.put("LD_LIBRARY_PATH", nativeDir().getAbsolutePath());
        env.put("HOME", "/root");
        env.put("USER", "root");
        env.put("TERM", "xterm-256color");
        env.put("LANG", "C.UTF-8");
        env.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        if (extraEnv != null) env.putAll(extraEnv);
        return pb;
    }

    private static void pumpOutput(Process p, String tag) {
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    log(tag, line);
                    if (tag.equals("bot")) {
                        Matcher m = Pattern.compile("KODE PAIRING:\\s*([A-Z0-9]{4}-[A-Z0-9]{4})").matcher(line);
                        if (m.find()) pairingCode = m.group(1);
                    }
                }
            } catch (IOException ignored) {}
        }, "vpsku-log-" + tag);
        t.setDaemon(true);
        t.start();
    }

    /** Jalankan perintah Debian, tunggu selesai. Kembalikan kode keluar (-1 timeout). */
    public static int runDebian(String shellCmd, String tag, int timeoutSec, Map<String, String> extraEnv) {
        if (!rootfsInstalled()) { log(tag, "Debian belum terpasang."); return -2; }
        try {
            Process p = prootBuilder(shellCmd, extraEnv).start();
            pumpOutput(p, tag);
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) {
                log(tag, "Perintah melewati batas " + timeoutSec + " detik, dihentikan.");
                killTree(p);
                return -1;
            }
            return p.exitValue();
        } catch (Exception e) {
            log(tag, "Gagal menjalankan perintah: " + e.getMessage());
            return -3;
        }
    }

    private static void killTree(Process p) {
        // Process.descendants baru ada di API 26; pakai refleksi agar aman di minSdk 24.
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Object stream = Process.class.getMethod("descendants").invoke(p);
                stream.getClass().getMethod("forEach", java.util.function.Consumer.class)
                        .invoke(stream, (java.util.function.Consumer<Object>) handle -> {
                            try { handle.getClass().getMethod("destroyForcibly").invoke(handle); }
                            catch (Throwable ignored) {}
                        });
            }
        } catch (Throwable ignored) {}
        p.destroyForcibly();
    }

    // ---------- rootfs ----------
    public static void installRootfs(ProgressListener prog, DoneListener done) {
        runJob("Pasang Debian", () -> {
            try {
                long free = new StatFs(files().getAbsolutePath()).getAvailableBytes();
                if (free < 900L * 1024 * 1024) { done.onDone(false, "Ruang kosong kurang dari 900 MB."); return; }
                prog.onProgress("Mencari rilis Debian terbaru", 2);
                String base = "https://images.linuxcontainers.org/images/debian/bookworm/" + rootfsArch() + "/default/";
                String listing = httpGetText(base);
                Matcher m = Pattern.compile("(\\d{8}_\\d{2}:\\d{2})/").matcher(listing);
                String latest = null;
                while (m.find()) if (latest == null || m.group(1).compareTo(latest) > 0) latest = m.group(1);
                if (latest == null) { done.onDone(false, "Daftar rilis Debian tidak terbaca."); return; }
                String dirUrl = base + latest + "/";
                String fileUrl = dirUrl + "rootfs.tar.xz";
                log("sistem", "Rilis Debian: " + latest + " (" + rootfsArch() + ")");

                File cache = rootfsCache();
                File meta = new File(app.getCacheDir(), "rootfs.url");
                String oldUrl = meta.exists() ? new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8).trim() : "";
                if (!oldUrl.equals(fileUrl) && cache.exists()) { cache.delete(); log("sistem", "Cache unduhan rilis lama dibuang."); }
                Files.write(meta.toPath(), fileUrl.getBytes(StandardCharsets.UTF_8));

                prog.onProgress("Mengunduh rootfs Debian", 5);
                downloadResume(fileUrl, cache, pct -> prog.onProgress("Mengunduh rootfs Debian", 5 + pct * 55 / 100));

                prog.onProgress("Memverifikasi SHA-256", 62);
                String sums = httpGetText(dirUrl + "SHA256SUMS");
                String expected = null;
                for (String line : sums.split("\n")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2 && parts[1].replace("*", "").endsWith("rootfs.tar.xz")) expected = parts[0].toLowerCase();
                }
                if (expected == null) { done.onDone(false, "SHA256SUMS tidak memuat rootfs.tar.xz."); return; }
                String actual = sha256File(cache);
                if (!expected.equals(actual)) {
                    cache.delete(); meta.delete();
                    done.onDone(false, "SHA-256 rootfs tidak cocok, berkas dibuang. Coba lagi.");
                    return;
                }
                log("sistem", "SHA-256 rootfs cocok.");

                prog.onProgress("Mengekstrak Debian", 68);
                deleteRec(rootfsTmp());
                rootfsTmp().mkdirs();
                extractTarXz(cache, rootfsTmp(), pct -> prog.onProgress("Mengekstrak Debian", 68 + pct * 22 / 100));
                if (!new File(rootfsTmp(), "bin/bash").exists()) { done.onDone(false, "Hasil ekstrak tidak memuat bin/bash."); return; }
                stopAllServices();
                deleteRec(rootfs());
                if (!rootfsTmp().renameTo(rootfs())) { done.onDone(false, "Gagal memindahkan rootfs ke lokasi akhir."); return; }
                writeBaseConfig();
                copyScripts();

                prog.onProgress("Penyiapan dasar Debian (apt)", 92);
                int rc = runDebian("bash /root/.vpsku/scripts/base.sh", "sistem", 1800, null);
                if (rc != 0) { done.onDone(false, "Debian terpasang, tetapi penyiapan dasar gagal (kode " + rc + "). Lihat log Sistem di Terminal."); return; }
                prog.onProgress("Selesai", 100);
                done.onDone(true, "Debian bookworm terpasang dan siap.");
            } catch (Exception e) {
                log("sistem", "Pasang Debian gagal: " + e);
                done.onDone(false, "Pasang Debian gagal: " + e.getMessage());
            }
        });
    }

    private static void writeBaseConfig() throws IOException {
        writeText(new File(rootfs(), "etc/resolv.conf"), "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n");
        writeText(new File(rootfs(), "etc/hosts"), "127.0.0.1 localhost vpsku\n::1 localhost ip6-localhost\n");
        writeText(new File(rootfs(), "etc/hostname"), "vpsku\n");
        new File(rootfs(), "root/.vpsku/logs").mkdirs();
        new File(rootfs(), "var/www/html").mkdirs();
    }

    public static void copyScripts() throws IOException {
        File dst = new File(rootfs(), "root/.vpsku/scripts");
        dst.mkdirs();
        String[] names = app.getAssets().list("scripts");
        if (names == null) return;
        for (String n : names) {
            try (InputStream in = app.getAssets().open("scripts/" + n);
                 OutputStream os = new FileOutputStream(new File(dst, n))) { copy(in, os); }
        }
    }

    public static void deleteRootfs(DoneListener done) {
        runJob("Hapus Debian", () -> {
            stopAllServices();
            deleteRec(rootfs());
            deleteRec(rootfsTmp());
            rootfsCache().delete();
            new File(app.getCacheDir(), "rootfs.url").delete();
            log("sistem", "Debian dihapus. Sesi dan data bot di luar rootfs tetap dipertahankan.");
            done.onDone(true, "Debian dihapus. Sesi bot tetap aman di penyimpanan terpisah.");
        });
    }

    // ---------- layanan jangka panjang ----------
    private static String serviceCommand(String s) {
        switch (s) {
            case "web": return "mkdir -p /run/php /var/log/nginx; FPM=$(ls /usr/sbin/php-fpm* 2>/dev/null | head -1); [ -n \"$FPM\" ] && \"$FPM\" -F & exec nginx -c /etc/vpsku/nginx.conf -g 'daemon off;'";
            case "db": return "mkdir -p /run/mysqld; BIN=$(command -v mariadbd || command -v mysqld); exec \"$BIN\" --user=root --bind-address=127.0.0.1 --port=3306 --socket=/run/mysqld/mysqld.sock --pid-file=/run/mysqld/mysqld.pid --datadir=/var/lib/mysql";
            case "ssh": return "mkdir -p /run/sshd; exec /usr/sbin/sshd -D -e -f /etc/vpsku/sshd_config";
            case "bot": return "cd /root/vpsku-bot && exec node bot.js";
            default: return "true";
        }
    }

    public static boolean serviceInstalled(String s) {
        if (!rootfsInstalled()) return false;
        switch (s) {
            case "web": return new File(rootfs(), "usr/sbin/nginx").exists();
            case "db": return new File(rootfs(), "usr/sbin/mariadbd").exists() || new File(rootfs(), "usr/sbin/mysqld").exists();
            case "ssh": return new File(rootfs(), "usr/sbin/sshd").exists();
            case "bot": return new File(botHome(), "bot.js").exists()
                    && new File(botHome(), "node_modules/@whiskeysockets/baileys").exists();
            default: return false;
        }
    }

    public static boolean serviceRunning(String s) {
        synchronized (longProcs) {
            Process p = longProcs.get(s);
            return p != null && p.isAlive();
        }
    }
    public static boolean portOpen(int port) {
        try (Socket sock = new Socket()) {
            sock.connect(new java.net.InetSocketAddress("127.0.0.1", port), 400);
            return true;
        } catch (IOException e) { return false; }
    }
    public static long serviceUptimeSec(String s) {
        Long t = startedAt.get(s);
        return t == null || !serviceRunning(s) ? 0 : (System.currentTimeMillis() - t) / 1000;
    }
    public static boolean anyRunning() {
        for (String s : SERVICES) if (serviceRunning(s)) return true;
        return false;
    }

    public static synchronized void startService(String s) {
        if (!rootfsInstalled()) { log(s, "Debian belum terpasang."); return; }
        if (serviceRunning(s)) { log(s, serviceLabel(s) + " sudah berjalan."); return; }
        prefs.edit().putBoolean("want_" + s, true).apply();
        restarts.put(s, 0);
        launchService(s);
        ServerService.refresh(app);
    }

    private static void launchService(String s) {
        try {
            Map<String, String> env = new HashMap<>();
            if (s.equals("bot")) {
                String phone = prefs.getString("bot_phone", "");
                if (phone != null && !phone.isEmpty()) env.put("VPSKU_BOT_PHONE", phone);
                env.put("VPSKU_BOT_HOME", "/root/vpsku-bot");
                if (botBackupPasswordMem != null && !botBackupPasswordMem.isEmpty())
                    env.put("VPSKU_BACKUP_PASSWORD", botBackupPasswordMem);
                pairingCode = null;
            }
            Process p = prootBuilder(serviceCommand(s), env).start();
            synchronized (longProcs) { longProcs.put(s, p); }
            startedAt.put(s, System.currentTimeMillis());
            if (serverStartedAt == 0) serverStartedAt = System.currentTimeMillis();
            pumpOutput(p, s);
            log(s, serviceLabel(s) + " dinyalakan.");
            Thread mon = new Thread(() -> {
                int rc;
                try { rc = p.waitFor(); } catch (InterruptedException e) { return; }
                synchronized (longProcs) { if (longProcs.get(s) == p) longProcs.remove(s); }
                boolean want = prefs.getBoolean("want_" + s, false);
                int n = restarts.getOrDefault(s, 0);
                log(s, serviceLabel(s) + " berhenti (kode " + rc + ").");
                if (want && n < 5) {
                    restarts.put(s, n + 1);
                    int delay = Math.min(30, 3 * (n + 1));
                    log(s, "Mencoba menyalakan lagi dalam " + delay + " detik (" + (n + 1) + "/5)...");
                    try { Thread.sleep(delay * 1000L); } catch (InterruptedException ignored) {}
                    if (prefs.getBoolean("want_" + s, false) && !serviceRunning(s)) launchService(s);
                } else if (want) {
                    prefs.edit().putBoolean("want_" + s, false).apply();
                    log(s, "Auto-restart menyerah setelah 5 kali. Periksa log lalu nyalakan manual.");
                }
                if (!anyRunning()) serverStartedAt = 0;
                ServerService.refresh(app);
            }, "vpsku-mon-" + s);
            mon.setDaemon(true);
            mon.start();
        } catch (Exception e) {
            log(s, "Gagal menyalakan " + serviceLabel(s) + ": " + e.getMessage());
        }
    }

    public static synchronized void stopService(String s) {
        prefs.edit().putBoolean("want_" + s, false).apply();
        Process p;
        synchronized (longProcs) { p = longProcs.remove(s); }
        if (p != null) { killTree(p); log(s, serviceLabel(s) + " dimatikan."); }
        if (!anyRunning()) serverStartedAt = 0;
        ServerService.refresh(app);
    }
    public static void stopAllServices() { for (String s : SERVICES) stopService(s); }
    public static void restartService(String s) {
        stopService(s);
        new Thread(() -> {
            try { Thread.sleep(1200); } catch (InterruptedException ignored) {}
            startService(s);
        }).start();
    }

    public static void installService(String s, Map<String, String> env, DoneListener done) {
        runJob("Pasang " + serviceLabel(s), () -> {
            try { copyScripts(); } catch (IOException e) { done.onDone(false, e.getMessage()); return; }
            String script;
            switch (s) {
                case "web": script = "install-web.sh"; break;
                case "db": script = "install-db.sh"; break;
                case "ssh": script = "install-ssh.sh"; break;
                case "bot": script = "install-node.sh"; break;
                default: script = "base.sh";
            }
            int rc = runDebian("bash /root/.vpsku/scripts/" + script, s, 1800, env);
            if (rc != 0) { done.onDone(false, "Pasang " + serviceLabel(s) + " gagal (kode " + rc + "). Lihat log."); return; }
            if (s.equals("bot")) {
                try { copyBotAssets(); } catch (IOException e) { done.onDone(false, "Salin berkas bot gagal: " + e.getMessage()); return; }
                log("bot", "Memasang dependensi bot (npm ci)...");
                int rc2 = runDebian("cd /root/vpsku-bot && npm ci --ignore-scripts --no-audit --no-fund || npm install --ignore-scripts --no-audit --no-fund", "bot", 1800, null);
                if (rc2 != 0 || !serviceInstalled("bot")) { done.onDone(false, "Dependensi bot gagal dipasang (kode " + rc2 + "). Lihat log Bot."); return; }
            }
            done.onDone(true, serviceLabel(s) + " terpasang.");
        });
    }

    /** Salin berkas bot dari asset, menjaga sesi/data pengguna. */
    private static void copyBotAssets() throws IOException {
        copyAssetTree("bot", botHome(), true);
    }
    private static void copyAssetTree(String assetPath, File dst, boolean preserveUserData) throws IOException {
        String[] names = app.getAssets().list(assetPath);
        if (names == null || names.length == 0) {
            // berkas tunggal
            dst.getParentFile().mkdirs();
            try (InputStream in = app.getAssets().open(assetPath);
                 OutputStream os = new FileOutputStream(dst)) { copy(in, os); }
            return;
        }
        dst.mkdirs();
        for (String n : names) {
            if (preserveUserData && (n.equals("auth_info") || n.equals("db.json") || n.equals("db.json.bak") || n.endsWith(".vpskubak"))) continue;
            copyAssetTree(assetPath + "/" + n, new File(dst, n), preserveUserData);
        }
    }

    // ---------- info perangkat ----------
    public static String lanIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "-";
    }
    public static long[] ramInfo() {
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return new long[]{mi.totalMem - mi.availMem, mi.totalMem};
    }
    public static long[] storageInfo() {
        StatFs sf = new StatFs(files().getAbsolutePath());
        return new long[]{sf.getTotalBytes() - sf.getAvailableBytes(), sf.getTotalBytes()};
    }

    // ---------- PIN aplikasi ----------
    public static boolean pinSet() { return prefs.contains("pin_hash"); }
    public static void setPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] hash = pbkdf2(pin, salt);
        prefs.edit()
                .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("pin_hash", Base64.encodeToString(hash, Base64.NO_WRAP))
                .putInt("pin_fails", 0).putLong("pin_lock_until", 0).apply();
    }
    public static void clearPin() { prefs.edit().remove("pin_salt").remove("pin_hash").apply(); }
    /** @return 0 benar, >0 sisa kunci detik, -1 salah */
    public static long verifyPin(String pin) {
        long lockUntil = prefs.getLong("pin_lock_until", 0);
        long now = System.currentTimeMillis();
        if (lockUntil > now) return (lockUntil - now + 999) / 1000;
        byte[] salt = Base64.decode(prefs.getString("pin_salt", ""), Base64.NO_WRAP);
        byte[] expected = Base64.decode(prefs.getString("pin_hash", ""), Base64.NO_WRAP);
        byte[] actual = pbkdf2(pin, salt);
        if (MessageDigest.isEqual(expected, actual)) {
            prefs.edit().putInt("pin_fails", 0).apply();
            return 0;
        }
        int fails = prefs.getInt("pin_fails", 0) + 1;
        long lockSec = fails >= 3 ? Math.min(300, 15L << Math.min(4, fails - 3)) : 0;
        prefs.edit().putInt("pin_fails", fails)
                .putLong("pin_lock_until", lockSec > 0 ? now + lockSec * 1000 : 0).apply();
        return lockSec > 0 ? lockSec : -1;
    }
    private static byte[] pbkdf2(String pin, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, 120_000, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // ---------- cek update ----------
    public static void checkUpdate(DoneListener done) {
        new Thread(() -> {
            try {
                String json = httpGetText("https://api.github.com/repos/qioceky/vpsku/releases/latest");
                JSONObject o = new JSONObject(json);
                String tag = o.optString("tag_name", "");
                String url = o.optString("html_url", "");
                done.onDone(true, "Rilis terbaru: " + tag + "\n" + url);
            } catch (Exception e) {
                done.onDone(false, "Cek update gagal: " + e.getMessage());
            }
        }).start();
    }

    // ---------- ekspor/impor pengaturan (tanpa sesi/kata sandi) ----------
    public static String exportSettings() {
        try {
            JSONObject o = new JSONObject();
            o.put("app", "vpsku");
            o.put("ssh_bind_local", prefs.getBoolean("ssh_bind_local", false));
            o.put("kurangi_animasi", prefs.getBoolean("kurangi_animasi", false));
            return o.toString(2);
        } catch (Exception e) { return "{}"; }
    }
    public static boolean importSettings(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (!"vpsku".equals(o.optString("app"))) return false;
            prefs.edit()
                    .putBoolean("ssh_bind_local", o.optBoolean("ssh_bind_local", false))
                    .putBoolean("kurangi_animasi", o.optBoolean("kurangi_animasi", false))
                    .apply();
            return true;
        } catch (Exception e) { return false; }
    }

    // ---------- HTTP ----------
    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "VPSKu/0.1.0 (Android)");
        c.setInstanceFollowRedirects(true);
        return c;
    }
    private static String httpGetText(String url) throws IOException {
        HttpURLConnection c = open(url);
        int code = c.getResponseCode();
        if (code != 200) throw new IOException("HTTP " + code + " dari " + url);
        try (InputStream in = c.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }
    private interface Pct { void on(int pct); }
    private static void downloadResume(String url, File dst, Pct pct) throws IOException {
        long have = dst.exists() ? dst.length() : 0;
        HttpURLConnection c = open(url);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        boolean append = code == 206 && have > 0;
        if (code != 200 && code != 206) throw new IOException("Unduh rootfs HTTP " + code);
        long total = c.getContentLengthLong();
        if (append && total > 0) total += have;
        if (!append) have = 0;
        try (InputStream in = c.getInputStream();
             OutputStream os = new FileOutputStream(dst, append)) {
            byte[] buf = new byte[65536];
            long doneBytes = have;
            int n, lastPct = -1;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                doneBytes += n;
                if (total > 0) {
                    int p = (int) (doneBytes * 100 / total);
                    if (p != lastPct) { lastPct = p; pct.on(p); }
                }
            }
        }
        if (total > 0 && dst.length() < total) throw new IOException("Unduhan terputus di " + dst.length() + "/" + total + " byte; coba lagi untuk melanjutkan.");
    }
    private static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ---------- ekstrak tar.xz aman ----------
    private static void extractTarXz(File xzFile, File dstDir, Pct pct) throws IOException {
        long total = xzFile.length();
        long[] readCount = {0};
        InputStream counting = new java.io.FilterInputStream(new FileInputStream(xzFile)) {
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0) { readCount[0] += n; if (total > 0) pct.on((int) (readCount[0] * 100 / total)); }
                return n;
            }
        };
        String dstCanon = dstDir.getCanonicalPath();
        try (XZInputStream xz = new XZInputStream(counting)) {
            byte[] header = new byte[512];
            String longName = null;
            String paxPath = null;
            while (true) {
                int got = readFully(xz, header);
                if (got < 512) break;
                if (isZeroBlock(header)) break;
                String name = tarString(header, 0, 100);
                String prefix = tarString(header, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;
                long size = tarOctal(header, 124, 12);
                int mode = (int) tarOctal(header, 100, 8);
                char type = (char) header[156];
                String linkName = tarString(header, 157, 100);

                if (type == 'L') { // GNU longname
                    longName = new String(readExact(xz, size), StandardCharsets.UTF_8).trim();
                    skipPadding(xz, size);
                    continue;
                }
                if (type == 'x' || type == 'g') { // pax header
                    String data = new String(readExact(xz, size), StandardCharsets.UTF_8);
                    skipPadding(xz, size);
                    Matcher pm = Pattern.compile(" path=([^\\n]+)").matcher(data);
                    if (type == 'x' && pm.find()) paxPath = pm.group(1).trim();
                    continue;
                }
                if (longName != null) { name = longName; longName = null; }
                if (paxPath != null) { name = paxPath; paxPath = null; }

                String clean = name.replace('\\', '/');
                while (clean.startsWith("./")) clean = clean.substring(2);
                if (clean.isEmpty() || clean.equals(".")) { skipEntry(xz, size); continue; }
                File out = new File(dstDir, clean);
                String outCanon = out.getCanonicalPath();
                if (!outCanon.equals(dstCanon) && !outCanon.startsWith(dstCanon + File.separator)) {
                    throw new IOException("Entri tar menolak path traversal: " + clean);
                }
                switch (type) {
                    case '5': // direktori
                        out.mkdirs();
                        skipEntry(xz, size);
                        break;
                    case '2': { // symlink
                        out.getParentFile().mkdirs();
                        if (out.exists() || Files.isSymbolicLink(out.toPath())) deleteRec(out);
                        try { Files.createSymbolicLink(out.toPath(), new File(linkName).toPath()); }
                        catch (Exception e) { log("sistem", "Symlink gagal " + clean + " -> " + linkName); }
                        skipEntry(xz, size);
                        break;
                    }
                    case '1': { // hardlink: salin dari target bila ada
                        out.getParentFile().mkdirs();
                        File target = new File(dstDir, linkName.replaceFirst("^\\./", ""));
                        if (target.exists() && !Files.isSymbolicLink(target.toPath())) {
                            try { Files.createLink(out.toPath(), target.toPath()); }
                            catch (Exception e) {
                                try (InputStream in = new FileInputStream(target);
                                     OutputStream os = new FileOutputStream(out)) { copy(in, os); }
                            }
                        }
                        skipEntry(xz, size);
                        break;
                    }
                    case '0': case '\0': { // berkas biasa
                        out.getParentFile().mkdirs();
                        if (Files.isSymbolicLink(out.toPath())) out.delete();
                        try (OutputStream os = new FileOutputStream(out)) {
                            copyExact(xz, os, size);
                        }
                        skipPadding(xz, size);
                        if ((mode & 0111) != 0) out.setExecutable(true, false);
                        out.setReadable(true, false);
                        if ((mode & 0200) != 0) out.setWritable(true, false);
                        break;
                    }
                    default:
                        skipEntry(xz, size);
                }
            }
        }
    }
    private static boolean isZeroBlock(byte[] b) { for (byte x : b) if (x != 0) return false; return true; }
    private static String tarString(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8).trim();
    }
    private static long tarOctal(byte[] b, int off, int len) {
        // base-256 bila bit tinggi terpasang
        if ((b[off] & 0x80) != 0) {
            long v = b[off] & 0x7f;
            for (int i = 1; i < len; i++) v = (v << 8) | (b[off + i] & 0xff);
            return v;
        }
        String s = tarString(b, off, len).trim();
        if (s.isEmpty()) return 0;
        try { return Long.parseLong(s, 8); } catch (NumberFormatException e) { return 0; }
    }
    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int n = in.read(buf, total, buf.length - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }
    private static byte[] readExact(InputStream in, long size) throws IOException {
        byte[] data = new byte[(int) size];
        int total = 0;
        while (total < size) {
            int n = in.read(data, total, (int) size - total);
            if (n < 0) throw new IOException("Tar terpotong");
            total += n;
        }
        return data;
    }
    private static void copyExact(InputStream in, OutputStream os, long size) throws IOException {
        byte[] buf = new byte[65536];
        long left = size;
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) throw new IOException("Tar terpotong");
            os.write(buf, 0, n);
            left -= n;
        }
    }
    private static void skipPadding(InputStream in, long size) throws IOException {
        long pad = (512 - (size % 512)) % 512;
        skipExact(in, pad);
    }
    private static void skipEntry(InputStream in, long size) throws IOException {
        skipExact(in, size);
        skipPadding(in, size);
    }
    private static void skipExact(InputStream in, long n) throws IOException {
        byte[] buf = new byte[8192];
        long left = n;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) throw new IOException("Tar terpotong saat skip");
            left -= r;
        }
    }

    // ---------- util berkas ----------
    static void copy(InputStream in, OutputStream os) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
    }
    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        copy(in, bos);
        return bos.toByteArray();
    }
    private static void writeText(File f, String text) throws IOException {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
    public static void deleteRec(File f) {
        if (f == null || (!f.exists() && !Files.isSymbolicLink(f.toPath()))) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRec(k);
        }
        f.delete();
    }
    public static String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.0f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format("%.0f MB", b / 1048576.0);
        return String.format("%.1f GB", b / 1073741824.0);
    }
    public static String fmtUptime(long sec) {
        if (sec < 60) return sec + " dtk";
        if (sec < 3600) return (sec / 60) + " mnt " + (sec % 60) + " dtk";
        return (sec / 3600) + " jam " + ((sec % 3600) / 60) + " mnt";
    }
}
