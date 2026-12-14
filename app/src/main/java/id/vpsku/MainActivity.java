package id.vpsku;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * UI VPSKu gaya Terminal Hidup: panel gelap kehijauan, mono untuk status/log/angka,
 * pita status hidup, nav bawah berlabel jelas. Semua programatik, tulisan sendiri.
 */
public class MainActivity extends Activity {
    // token warna (kontras teks >= 4,5:1 di atas panel)
    static final int BG = 0xFF070B09, PANEL = 0xFF0D130F, PANEL2 = 0xFF121A14,
            LINE = 0xFF2A4234, TEXT = 0xFFE8F5EE, SUB = 0xFFB7D2C2, MUTED = 0xFF9DB8AA,
            GREEN = 0xFF3DDC84, GREEN_DARK = 0xFF0E2A1B, AMBER = 0xFFF5B544, RED = 0xFFFF8A8A;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private final List<View> tabPages = new ArrayList<>();
    private final List<LinearLayout> navItems = new ArrayList<>();
    private int currentTab = 0;
    private boolean unlocked = false;

    private TextView stripServer, stripBot, stripIp, stripUptime;
    private TextView debianStatus, statsText, serviceSummary, warnText;
    private ProgressBar installProgress;
    private TextView installStage;
    private final Map<String, TextView> svcStatus = new HashMap<>();
    private TextView logView, pairingView, botStatus;
    private ScrollView logScroll;
    private String logTag = "terminal";
    private final Map<String, Button> logChips = new HashMap<>();
    private EditText cmdInput, botPhone, botBackupPw, sshPassword;
    private Switch sshBindSwitch;
    private final List<String> cmdHistory = new ArrayList<>();
    private final Map<String, Boolean> portCache = new HashMap<>();
    private int histIdx = -1;

    private final Engine.LogListener logListener = (tag, line) -> ui.post(() -> {
        if (tag.equals(logTag) && logView != null) appendLogLine(line);
    });

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Engine.init(this);
        Engine.addLogListener(logListener);
        buildRoot();
        startTicker();
    }

    @Override protected void onDestroy() {
        Engine.removeLogListener(logListener);
        super.onDestroy();
    }

    // ---------- kerangka ----------
    private void buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        root.addView(buildStatusStrip());

        content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(content);

        if (Engine.pinSet() && !unlocked) {
            content.addView(buildLockPage());
        } else {
            tabPages.clear();
            tabPages.add(scrollPage(buildBeranda()));
            tabPages.add(scrollPage(buildLayanan()));
            tabPages.add(scrollPage(buildTerminal()));
            tabPages.add(scrollPage(buildBot()));
            tabPages.add(scrollPage(buildAtur()));
            for (View p : tabPages) content.addView(p);
            showTab(0, false);
        }
        root.addView(buildNav());
        setContentView(root);
        refreshAll();
    }

    private View buildStatusStrip() {
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setBackgroundColor(PANEL2);
        strip.setPadding(dp(8), dp(6), dp(8), dp(6));
        stripServer = stripCell(strip, "SERVER");
        stripBot = stripCell(strip, "BOT");
        stripIp = stripCell(strip, "IP LAN");
        stripUptime = stripCell(strip, "UPTIME");
        strip.setContentDescription("Pita status: server, bot, IP LAN, dan uptime");
        return strip;
    }
    private TextView stripCell(LinearLayout parent, String label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        TextView l = text(label, 10, MUTED, true);
        l.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        TextView v = text("-", 11, TEXT, true);
        v.setTypeface(Typeface.MONOSPACE);
        v.setSingleLine(true);
        cell.addView(l); cell.addView(v);
        parent.addView(cell);
        return v;
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(PANEL);
        nav.setPadding(dp(4), dp(4), dp(4), dp(6));
        String[] labels = {"Beranda", "Layanan", "Terminal", "Bot", "Atur"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_layers, R.drawable.ic_terminal, R.drawable.ic_bot, R.drawable.ic_gear};
        navItems.clear();
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setLayoutParams(new LinearLayout.LayoutParams(0, dp(60), 1));
            item.setContentDescription("Tab " + labels[i]);
            item.setFocusable(true);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
            iv.setContentDescription(labels[i]);
            TextView tv = text(labels[i], 12, SUB, false);
            tv.setGravity(Gravity.CENTER);
            item.addView(iv); item.addView(tv);
            item.setOnClickListener(v -> {
                if (Engine.pinSet() && !unlocked) { toast("Buka kunci dulu dengan PIN."); return; }
                showTab(idx, true);
            });
            navItems.add(item);
            nav.addView(item);
        }
        return nav;
    }

    private void showTab(int idx, boolean animate) {
        currentTab = idx;
        for (int i = 0; i < tabPages.size(); i++) {
            View p = tabPages.get(i);
            p.setVisibility(i == idx ? View.VISIBLE : View.GONE);
            if (i == idx && animate && !reducedMotion()) {
                p.setAlpha(0f);
                p.animate().alpha(1f).setDuration(180).start();
            }
        }
        for (int i = 0; i < navItems.size(); i++) {
            LinearLayout item = navItems.get(i);
            boolean active = i == idx;
            item.setBackground(active ? rounded(GREEN_DARK, LINE, 10) : null);
            ImageView iv = (ImageView) item.getChildAt(0);
            iv.setColorFilter(active ? GREEN : MUTED);
            TextView tv = (TextView) item.getChildAt(1);
            tv.setTextColor(active ? GREEN : SUB);
            tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        }
        refreshAll();
    }
    private boolean reducedMotion() { return Engine.prefs().getBoolean("kurangi_animasi", false); }

    private ScrollView scrollPage(View inner) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(inner);
        return sv;
    }
    private LinearLayout page() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(14), dp(12), dp(14), dp(24));
        return p;
    }

    // ---------- komponen ----------
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    TextView text(String s, int sp, int color, boolean mono) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (mono) t.setTypeface(Typeface.MONOSPACE);
        t.setLineSpacing(0, 1.15f);
        return t;
    }
    GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }
    LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(PANEL, LINE, 10));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        if (title != null) {
            TextView t = text(title, 15, TEXT, false);
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            t.setPadding(0, 0, 0, dp(6));
            c.addView(t);
        }
        parent.addView(c);
        return c;
    }
    Button btn(LinearLayout parent, String label, boolean primary, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(primary ? 0xFF06240F : TEXT);
        b.setBackground(rounded(primary ? GREEN : PANEL2, primary ? GREEN : LINE, 8));
        b.setMinHeight(dp(48));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setContentDescription(label);
        LinearLayout.LayoutParams lp = parent != null
                ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, dp(4), dp(8), dp(4));
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        if (parent != null) parent.addView(b);
        return b;
    }
    LinearLayout buttonRow(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.START);
        parent.addView(r);
        return r;
    }
    EditText field(LinearLayout parent, String label, String hint, boolean password) {
        TextView l = text(label, 13, SUB, false);
        l.setPadding(0, dp(8), 0, dp(4));
        parent.addView(l);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
        e.setBackground(rounded(PANEL2, LINE, 8));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setMinHeight(dp(52));
        e.setContentDescription(label);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.addView(e);
        return e;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    void confirm(String title, String msg, Runnable yes) {
        new AlertDialog.Builder(this)
                .setTitle(title).setMessage(msg)
                .setPositiveButton("Ya, lanjut", (d, w) -> yes.run())
                .setNegativeButton("Batal", null)
                .show();
    }
    void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    // ---------- kunci PIN ----------
    private View buildLockPage() {
        LinearLayout p = page();
        TextView title = text("VPSKu terkunci", 22, TEXT, true);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        p.addView(title);
        p.addView(text("Masukkan PIN aplikasi untuk membuka panel.", 14, SUB, false));
        LinearLayout c = card(p, null);
        EditText pin = field(c, "PIN", "PIN angka", true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        TextView err = text("", 13, RED, false);
        c.addView(err);
        LinearLayout row = buttonRow(c);
        btn(row, "Buka kunci", true, v -> {
            long r = Engine.verifyPin(pin.getText().toString());
            if (r == 0) { unlocked = true; buildRoot(); }
            else if (r > 0) err.setText("Terlalu banyak percobaan salah. Coba lagi dalam " + r + " detik.");
            else err.setText("PIN salah.");
            pin.setText("");
        });
        ScrollView sv = new ScrollView(this);
        sv.addView(p);
        return sv;
    }

    // ---------- Beranda ----------
    private View buildBeranda() {
        LinearLayout p = page();
        TextView title = text("> VPSKu", 24, GREEN, true);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        p.addView(title);
        TextView sub = text("Server Debian + bot WhatsApp di HP ini. Tanpa aktivasi, tanpa akun.", 13, SUB, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        p.addView(sub);

        LinearLayout debian = card(p, "Debian bookworm");
        debianStatus = text("-", 13, SUB, true);
        debian.addView(debianStatus);
        installStage = text("", 12, MUTED, true);
        debian.addView(installStage);
        installProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        installProgress.setMax(100);
        installProgress.setVisibility(View.GONE);
        debian.addView(installProgress);
        LinearLayout dRow = buttonRow(debian);
        btn(dRow, "Pasang Debian", true, v -> {
            if (Engine.isBusy()) { toast("Masih ada pekerjaan: " + Engine.busyJob()); return; }
            confirm("Pasang Debian?",
                    "Mengunduh rootfs Debian bookworm resmi (sekitar 90 MB) dari images.linuxcontainers.org, memverifikasi SHA-256, lalu penyiapan dasar apt. Sesi bot yang sudah ada tidak disentuh.",
                    () -> {
                        installProgress.setVisibility(View.VISIBLE);
                        Engine.installRootfs(
                                (tahap, pct) -> ui.post(() -> {
                                    installStage.setText(tahap + " " + pct + "%");
                                    installProgress.setProgress(pct);
                                }),
                                (ok, msg) -> ui.post(() -> {
                                    installProgress.setVisibility(View.GONE);
                                    installStage.setText("");
                                    toast(msg);
                                    refreshAll();
                                }));
                    });
        });
        btn(dRow, "Hapus Debian", false, v -> confirm("Hapus Debian?",
                "Rootfs Debian dan semua layanan di dalamnya dihapus. Sesi + data bot disimpan terpisah di luar rootfs dan TIDAK ikut terhapus.",
                () -> Engine.deleteRootfs((ok, msg) -> ui.post(() -> { toast(msg); refreshAll(); }))));

        LinearLayout server = card(p, "Server");
        LinearLayout sRow = buttonRow(server);
        btn(sRow, "Nyalakan semua", true, v -> {
            requestNotifPermission();
            int started = 0;
            for (String s : Engine.SERVICES) if (Engine.serviceInstalled(s)) { Engine.startService(s); started++; }
            toast(started == 0 ? "Belum ada layanan terpasang. Buka tab Layanan." : "Menyalakan " + started + " layanan...");
            refreshAll();
        });
        btn(sRow, "Matikan semua", false, v -> { Engine.stopAllServices(); refreshAll(); });
        serviceSummary = text("-", 13, SUB, true);
        server.addView(serviceSummary);

        LinearLayout stats = card(p, "Perangkat");
        statsText = text("-", 13, SUB, true);
        stats.addView(statsText);

        LinearLayout warn = card(p, "Keamanan");
        warnText = text("", 13, AMBER, false);
        warn.addView(warnText);
        return p;
    }

    // ---------- Layanan ----------
    private View buildLayanan() {
        LinearLayout p = page();
        TextView title = text("Layanan", 20, TEXT, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(10));
        p.addView(title);
        for (String s : Engine.SERVICES) {
            if (s.equals("bot")) continue; // bot punya tab sendiri
            LinearLayout c = card(p, Engine.serviceLabel(s));
            TextView st = text("-", 13, SUB, true);
            svcStatus.put(s, st);
            c.addView(st);
            if (s.equals("web")) c.addView(text("Situs di /var/www/html, buka http://IP-LAN:8080 dari perangkat lain.", 12, MUTED, false));
            if (s.equals("db")) c.addView(text("Hanya mendengarkan 127.0.0.1:3306, tidak terbuka ke jaringan.", 12, MUTED, false));
            if (s.equals("ssh")) {
                c.addView(text("Login root dengan kata sandi. Di Wi-Fi bersama, kata sandi lemah bisa ditebak orang lain.", 12, AMBER, false));
                sshPassword = field(c, "Kata sandi SSH (min. 10 karakter)", "Kata sandi baru", true);
                sshBindSwitch = new Switch(this);
                sshBindSwitch.setText("Hanya dari HP ini (bind 127.0.0.1)");
                sshBindSwitch.setTextColor(TEXT);
                sshBindSwitch.setTextSize(14);
                sshBindSwitch.setMinHeight(dp(48));
                sshBindSwitch.setChecked(Engine.prefs().getBoolean("ssh_bind_local", false));
                sshBindSwitch.setContentDescription("SSH hanya dari HP ini");
                c.addView(sshBindSwitch);
            }
            LinearLayout row = buttonRow(c);
            btn(row, "Pasang", false, v -> installSvc(s));
            btn(row, "Nyalakan", true, v -> { requestNotifPermission(); Engine.startService(s); refreshAll(); });
            btn(row, "Matikan", false, v -> { Engine.stopService(s); refreshAll(); });
            LinearLayout row2 = buttonRow(c);
            btn(row2, "Restart", false, v -> { Engine.restartService(s); refreshAll(); });
            btn(row2, "Lihat log", false, v -> { setLogTag(s); showTab(2, true); });
        }
        return p;
    }

    private void installSvc(String s) {
        if (!Engine.rootfsInstalled()) { toast("Pasang Debian dulu di Beranda."); return; }
        if (Engine.isBusy()) { toast("Masih ada pekerjaan: " + Engine.busyJob()); return; }
        Map<String, String> env = new HashMap<>();
        if (s.equals("ssh")) {
            String pw = sshPassword == null ? "" : sshPassword.getText().toString();
            boolean local = sshBindSwitch != null && sshBindSwitch.isChecked();
            Engine.prefs().edit().putBoolean("ssh_bind_local", local).apply();
            env.put("VPSKU_SSH_BIND", local ? "127.0.0.1" : "0.0.0.0");
            if (!pw.isEmpty()) {
                if (pw.length() < 10) { toast("Kata sandi SSH minimal 10 karakter."); return; }
                env.put("VPSKU_SSH_PASSWORD", pw);
            } else if (!Engine.serviceInstalled("ssh")) {
                toast("Isi kata sandi SSH dulu (min. 10 karakter).");
                return;
            }
        }
        toast("Memasang " + Engine.serviceLabel(s) + "... lihat log di Terminal.");
        Engine.installService(s, env, (ok, msg) -> ui.post(() -> { toast(msg); refreshAll(); }));
    }

    // ---------- Terminal ----------
    private View buildTerminal() {
        LinearLayout p = page();
        TextView title = text("Terminal Debian", 20, TEXT, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(8));
        p.addView(title);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[][] tags = {{"terminal", "Terminal"}, {"sistem", "Sistem"}, {"web", "Web"}, {"db", "DB"}, {"ssh", "SSH"}, {"bot", "Bot"}};
        for (String[] t : tags) {
            Button b = btn(null, t[1], false, v -> setLogTag(t[0]));
            b.setMinHeight(dp(44));
            b.setTextSize(12);
            logChips.put(t[0], b);
            chips.addView(b);
        }
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.addView(chips);
        p.addView(hsv);

        logScroll = new ScrollView(this);
        logScroll.setBackground(rounded(PANEL, LINE, 10));
        logScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(320)));
        logView = text("", 12, 0xFFC9E8D4, true);
        logView.setPadding(dp(10), dp(8), dp(10), dp(8));
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        p.addView(logScroll);

        cmdInput = field(p, "Perintah Debian", "mis. apt update", false);
        cmdInput.setTypeface(Typeface.MONOSPACE);
        LinearLayout row = buttonRow(p);
        btn(row, "Kirim perintah", true, v -> runCommand());
        btn(row, "Riwayat atas", false, v -> {
            if (cmdHistory.isEmpty()) return;
            histIdx = Math.max(0, histIdx < 0 ? cmdHistory.size() - 1 : histIdx - 1);
            cmdInput.setText(cmdHistory.get(histIdx));
            cmdInput.setSelection(cmdInput.getText().length());
        });
        LinearLayout quick = buttonRow(p);
        for (String q : new String[]{"apt update", "df -h", "free -m", "ps aux"}) {
            btn(quick, q, false, v -> { cmdInput.setText(q); runCommand(); });
        }
        LinearLayout row2 = buttonRow(p);
        btn(row2, "Salin log", false, v -> copyText("log-" + logTag, logView.getText().toString()));
        btn(row2, "Bersihkan log", false, v -> { Engine.clearLog(logTag); logView.setText(""); });
        setLogTag("terminal");
        return p;
    }

    private void setLogTag(String tag) {
        logTag = tag;
        for (Map.Entry<String, Button> e : logChips.entrySet()) {
            boolean active = e.getKey().equals(tag);
            e.getValue().setBackground(rounded(active ? GREEN_DARK : PANEL2, active ? GREEN : LINE, 8));
            e.getValue().setTextColor(active ? GREEN : TEXT);
        }
        if (logView != null) {
            StringBuilder sb = new StringBuilder();
            for (String line : Engine.logSnapshot(tag)) sb.append(line).append('\n');
            logView.setText(sb.toString());
            scrollLogBottom();
        }
    }
    private void appendLogLine(String line) {
        logView.append(line + "\n");
        scrollLogBottom();
    }
    private void scrollLogBottom() {
        if (logScroll != null) logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }
    private void runCommand() {
        String cmd = cmdInput.getText().toString().trim();
        if (cmd.isEmpty()) return;
        if (!Engine.rootfsInstalled()) { toast("Pasang Debian dulu di Beranda."); return; }
        if (Engine.isBusy()) { toast("Masih ada pekerjaan: " + Engine.busyJob()); return; }
        cmdHistory.add(cmd);
        histIdx = -1;
        cmdInput.setText("");
        setLogTag("terminal");
        Engine.log("terminal", "$ " + cmd);
        Engine.runJob("Perintah terminal", () -> {
            int rc = Engine.runDebian(cmd, "terminal", 900, null);
            Engine.log("terminal", "[selesai, kode " + rc + "]");
        });
    }
    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        toast("Disalin.");
    }

    // ---------- Bot ----------
    private View buildBot() {
        LinearLayout p = page();
        TextView title = text("Bot WhatsApp", 20, TEXT, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(8));
        p.addView(title);
        p.addView(text("Bot tulisan VPSKu (Node.js + Baileys). Pairing memakai kode 8 digit, sesi tersimpan di luar rootfs sehingga aman saat Debian dipasang ulang.", 13, SUB, false));

        LinearLayout c = card(p, "Kendali bot");
        botStatus = text("-", 13, SUB, true);
        c.addView(botStatus);
        pairingView = text("", 20, AMBER, true);
        pairingView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        pairingView.setContentDescription("Kode pairing bot");
        c.addView(pairingView);
        botPhone = field(c, "Nomor bot (format 62...)", "6281234567890", false);
        botPhone.setInputType(InputType.TYPE_CLASS_PHONE);
        botPhone.setText(Engine.prefs().getString("bot_phone", ""));
        botBackupPw = field(c, "Kata sandi backup sesi (opsional, hanya di memori)", "Untuk perintah .backup di chat", true);
        LinearLayout row = buttonRow(c);
        btn(row, "Pasang / perbarui bot", false, v -> {
            if (!Engine.rootfsInstalled()) { toast("Pasang Debian dulu di Beranda."); return; }
            if (Engine.isBusy()) { toast("Masih ada pekerjaan: " + Engine.busyJob()); return; }
            saveBotFields();
            toast("Memasang bot... lihat log Bot di Terminal.");
            Engine.installService("bot", null, (ok, msg) -> ui.post(() -> { toast(msg); refreshAll(); }));
        });
        LinearLayout row2 = buttonRow(c);
        btn(row2, "Nyalakan bot", true, v -> {
            saveBotFields();
            requestNotifPermission();
            Engine.startService("bot");
            setLogTag("bot");
            refreshAll();
        });
        btn(row2, "Matikan", false, v -> { Engine.stopService("bot"); refreshAll(); });
        btn(row2, "Restart", false, v -> { saveBotFields(); Engine.restartService("bot"); refreshAll(); });
        LinearLayout row3 = buttonRow(c);
        btn(row3, "Lihat log bot", false, v -> { setLogTag("bot"); showTab(2, true); });

        LinearLayout guide = card(p, "Cara pairing");
        guide.addView(text("1. Isi nomor bot, pasang bot, lalu Nyalakan bot.\n"
                + "2. Kode pairing 8 digit muncul di kartu ini dan di log Bot.\n"
                + "3. Di WhatsApp nomor bot: Pengaturan, Perangkat tertaut, Tautkan perangkat, Tautkan dengan nomor telepon, masukkan kode.\n"
                + "4. Di grup, jadikan bot admin agar antilink/kick bekerja. Ketik .menu di chat untuk daftar perintah.\n"
                + "Catatan: Baileys adalah klien tidak resmi; nomor bisa dibatasi WhatsApp. Pakai nomor khusus bot, bukan nomor utama.", 13, SUB, false));
        return p;
    }
    private void saveBotFields() {
        if (botPhone != null) {
            String phone = botPhone.getText().toString().replaceAll("[^0-9]", "");
            Engine.prefs().edit().putString("bot_phone", phone).apply();
        }
        if (botBackupPw != null) {
            String pw = botBackupPw.getText().toString();
            Engine.botBackupPasswordMem = pw.isEmpty() ? null : pw;
        }
    }

    // ---------- Atur ----------
    private View buildAtur() {
        LinearLayout p = page();
        TextView title = text("Pengaturan", 20, TEXT, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(10));
        p.addView(title);

        LinearLayout pinCard = card(p, "PIN kunci aplikasi");
        pinCard.addView(text(Engine.pinSet() ? "PIN aktif. Panel terkunci setiap aplikasi dibuka ulang." : "PIN belum aktif (opsional).", 13, SUB, false));
        EditText pinField = field(pinCard, "PIN baru (min. 4 angka)", "PIN baru", true);
        pinField.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        LinearLayout pinRow = buttonRow(pinCard);
        btn(pinRow, "Simpan PIN", true, v -> {
            String pin = pinField.getText().toString();
            if (pin.length() < 4) { toast("PIN minimal 4 angka."); return; }
            Engine.setPin(pin);
            pinField.setText("");
            toast("PIN tersimpan.");
            buildRoot();
            showTab(4, false);
        });
        if (Engine.pinSet()) btn(pinRow, "Hapus PIN", false, v -> confirm("Hapus PIN?", "Panel tidak lagi terkunci saat aplikasi dibuka.", () -> {
            Engine.clearPin();
            buildRoot();
            showTab(4, false);
        }));

        LinearLayout uiCard = card(p, "Tampilan");
        Switch motion = new Switch(this);
        motion.setText("Kurangi animasi");
        motion.setTextColor(TEXT);
        motion.setTextSize(14);
        motion.setMinHeight(dp(48));
        motion.setChecked(reducedMotion());
        motion.setContentDescription("Kurangi animasi");
        motion.setOnCheckedChangeListener((b, checked) ->
                Engine.prefs().edit().putBoolean("kurangi_animasi", checked).apply());
        uiCard.addView(motion);
        uiCard.addView(text("Tema gelap terminal adalah identitas VPSKu; tema terang direncanakan tahap berikut.", 12, MUTED, false));

        LinearLayout dataCard = card(p, "Data dan update");
        LinearLayout dRow = buttonRow(dataCard);
        btn(dRow, "Cek update", false, v -> Engine.checkUpdate((ok, msg) -> ui.post(() ->
                new AlertDialog.Builder(this).setTitle("Update VPSKu").setMessage(msg)
                        .setPositiveButton("Tutup", null).show())));
        btn(dRow, "Ekspor pengaturan", false, v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "vpsku-pengaturan.json");
            startActivityForResult(i, 21);
        });
        LinearLayout dRow2 = buttonRow(dataCard);
        btn(dRow2, "Impor pengaturan", false, v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("application/json");
            startActivityForResult(i, 22);
        });
        btn(dRow2, "Lihat log crash", false, v -> {
            File f = new File(getFilesDir(), "crash.log");
            String body = "Belum ada log crash.";
            try { if (f.exists()) body = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
            catch (Exception ignored) {}
            final String shown = body.length() > 6000 ? body.substring(body.length() - 6000) : body;
            new AlertDialog.Builder(this).setTitle("Log crash").setMessage(shown)
                    .setPositiveButton("Salin", (d, w) -> copyText("crash-vpsku", shown))
                    .setNegativeButton("Tutup", null).show();
        });
        dataCard.addView(text("Ekspor pengaturan tidak menyertakan sesi bot, PIN, atau kata sandi apa pun.", 12, MUTED, false));

        LinearLayout about = card(p, "Tentang dan lisensi");
        about.addView(text("VPSKu 0.1.0 (code 1)\n"
                + "Server Debian lokal + bot WhatsApp, clean-room tulisan sendiri.\n\n"
                + "Komponen terbuka: proot (GPL-2.0), libtalloc (GPL-3.0), libandroid-shmem, XZ for Java (domain publik), Baileys (MIT), pino (MIT). Rincian asal dan hash biner ada di berkas NOTICE pada repositori.\n"
                + "Rootfs Debian dari images.linuxcontainers.org, diverifikasi SHA-256.\n"
                + "Mode root/chroot belum ada di v0.1.0; tahap berikut.", 13, SUB, false));
        return p;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                if (requestCode == 21) {
                    try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                        os.write(Engine.exportSettings().getBytes(StandardCharsets.UTF_8));
                    }
                    ui.post(() -> toast("Pengaturan diekspor."));
                } else if (requestCode == 22) {
                    StringBuilder sb = new StringBuilder();
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    }
                    boolean ok = Engine.importSettings(sb.toString());
                    ui.post(() -> { toast(ok ? "Pengaturan diimpor." : "Berkas bukan pengaturan VPSKu."); buildRoot(); showTab(4, false); });
                }
            } catch (Exception e) {
                ui.post(() -> toast("Gagal: " + e.getMessage()));
            }
        }).start();
    }

    // ---------- refresh ----------
    private void startTicker() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                new Thread(() -> {
                    for (String s : Engine.SERVICES) {
                        int port = Engine.servicePort(s);
                        if (port > 0 && Engine.serviceRunning(s)) portCache.put(s, Engine.portOpen(port));
                    }
                    ui.post(MainActivity.this::refreshAll);
                }).start();
                refreshAll();
                ui.postDelayed(this, 2000);
            }
        }, 2000);
    }

    private void refreshAll() {
        if (stripServer == null) return;
        boolean anySvc = false;
        for (String s : new String[]{"web", "db", "ssh"}) if (Engine.serviceRunning(s)) anySvc = true;
        stripServer.setText(anySvc ? "● JALAN" : "○ MATI");
        stripServer.setTextColor(anySvc ? GREEN : MUTED);
        stripServer.setContentDescription("Server " + (anySvc ? "jalan" : "mati"));
        boolean bot = Engine.serviceRunning("bot");
        stripBot.setText(bot ? "● JALAN" : "○ MATI");
        stripBot.setTextColor(bot ? GREEN : MUTED);
        stripBot.setContentDescription("Bot " + (bot ? "jalan" : "mati"));
        stripIp.setText(Engine.lanIp());
        stripUptime.setText(Engine.serverStartedAt == 0 ? "-" :
                Engine.fmtUptime((System.currentTimeMillis() - Engine.serverStartedAt) / 1000));

        if (debianStatus != null) {
            debianStatus.setText(Engine.rootfsInstalled()
                    ? "Terpasang: Debian bookworm " + Engine.rootfsArch() + " (proot, non-root)"
                    : "Belum terpasang. Pasang Debian untuk memulai.");
            debianStatus.setTextColor(Engine.rootfsInstalled() ? GREEN : AMBER);
        }
        if (serviceSummary != null) {
            StringBuilder sb = new StringBuilder();
            for (String s : Engine.SERVICES) sb.append(serviceLine(s)).append('\n');
            serviceSummary.setText(sb.toString().trim());
        }
        if (statsText != null) {
            long[] ram = Engine.ramInfo();
            long[] sto = Engine.storageInfo();
            statsText.setText("RAM      " + Engine.fmtBytes(ram[0]) + " / " + Engine.fmtBytes(ram[1]) + "\n"
                    + "Storage  " + Engine.fmtBytes(sto[0]) + " / " + Engine.fmtBytes(sto[1]) + "\n"
                    + "IP LAN   " + Engine.lanIp() + "\n"
                    + "Arsitektur " + Engine.abi());
        }
        if (warnText != null) {
            StringBuilder w = new StringBuilder();
            if (Engine.serviceRunning("ssh") && !Engine.prefs().getBoolean("ssh_bind_local", false))
                w.append("SSH terbuka ke jaringan lokal (port 2222). Pastikan kata sandinya kuat atau aktifkan bind 127.0.0.1 di Layanan.\n");
            w.append("Sesi bot adalah kunci akun WhatsApp. Backup sesi hanya lewat perintah .backup terenkripsi, jangan bagikan folder sesi.");
            warnText.setText(w.toString());
        }
        for (Map.Entry<String, TextView> e : svcStatus.entrySet()) {
            e.getValue().setText(serviceLine(e.getKey()));
            e.getValue().setTextColor(Engine.serviceRunning(e.getKey()) ? GREEN : SUB);
        }
        if (botStatus != null) {
            botStatus.setText(serviceLine("bot"));
            botStatus.setTextColor(Engine.serviceRunning("bot") ? GREEN : SUB);
        }
        if (pairingView != null) {
            pairingView.setText(Engine.pairingCode != null && Engine.serviceRunning("bot")
                    ? "KODE PAIRING: " + Engine.pairingCode : "");
        }
    }

    private String serviceLine(String s) {
        String name = Engine.serviceLabel(s);
        int port = Engine.servicePort(s);
        String portTxt = port > 0 ? " :" + port : "";
        if (!Engine.rootfsInstalled()) return name + portTxt + "  — Debian belum terpasang";
        if (!Engine.serviceInstalled(s)) return name + portTxt + "  — belum terpasang";
        if (Engine.serviceRunning(s)) {
            String extra = "";
            if (port > 0) extra = Boolean.TRUE.equals(portCache.get(s)) ? "  port terbuka" : "  port belum menjawab";
            return name + portTxt + "  ● JALAN  " + Engine.fmtUptime(Engine.serviceUptimeSec(s)) + extra;
        }
        return name + portTxt + "  ○ mati";
    }
}
