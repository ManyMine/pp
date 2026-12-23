package app.emuiso;
import android.app.*;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    static final int BG = 0xff12151d, CARD = 0xff1e2330, TEXT = 0xfff2f4f8, SOFT = 0xff9aa3b5;
    static final String[] NAMES = {"Windows", "Linux", "Mac", "Outros"};
    static final String[] HINTS = {"XP, 7, 10", "Distros x86_64 e ARM64", "PowerPC: OS 9 e OS X até 10.5", "BSD, DOS, ReactOS…"};
    static final int[] COLORS = {0xff3d8bfd, 0xfff2a93b, 0xffa78bfa, 0xff34c38f};

    private Process vm;
    private VncView screen;
    private TextView status;
    private int type, mem, cpu, disk, perf;
    private volatile boolean busy;
    private boolean running;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        home();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private File file(String kind) { return new File(getFilesDir(), kind + "-" + type + ".img"); }
    private void say(String s) { runOnUiThread(() -> status.setText(s)); }

    private GradientDrawable round(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(16));
        return d;
    }

    private TextView text(ViewGroup p, String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, dp(4), 0, dp(4));
        p.addView(t);
        return t;
    }

    private TextView button(ViewGroup p, String s, int color, Runnable r) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(TEXT);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x55ffffff), round(color), null));
        t.setOnClickListener(v -> r.run());
        boolean row = p instanceof LinearLayout && ((LinearLayout) p).getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(row ? -2 : -1, -2);
        lp.setMargins(dp(4), dp(6), dp(4), dp(6));
        p.addView(t, lp);
        return t;
    }

    private LinearLayout page() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(BG);
        l.setFitsSystemWindows(true);
        return l;
    }

    private void scroll(LinearLayout content) {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(BG);
        s.setFillViewport(true);
        s.addView(content);
        setContentView(s);
    }

    private void home() {
        running = false;
        LinearLayout p = page();
        p.setPadding(dp(20), dp(24), dp(20), dp(20));
        text(p, "EmuISO", 32, TEXT).setTypeface(Typeface.DEFAULT_BOLD);
        text(p, "Qual sistema você quer ligar?", 16, SOFT);
        for (int i = 0; i < NAMES.length; i++) {
            int n = i;
            TextView c = button(p, NAMES[i] + "\n" + HINTS[i], CARD, () -> { type = n; setup(); });
            c.setGravity(Gravity.CENTER_VERTICAL);
            c.setMinHeight(dp(88));
            c.setTextSize(18);
            GradientDrawable dot = round(COLORS[i]);
            dot.setSize(dp(12), dp(48));
            c.setCompoundDrawablesWithIntrinsicBounds(dot, null, null, null);
            c.setCompoundDrawablePadding(dp(16));
        }
        scroll(p);
    }

    private void chips(LinearLayout p, String label, String[] items, int selected, java.util.function.IntConsumer pick) {
        text(p, label, 14, SOFT);
        LinearLayout row = new LinearLayout(this);
        List<TextView> all = new ArrayList<>();
        for (int i = 0; i < items.length; i++) {
            int n = i;
            all.add(button(row, items[i], i == selected ? COLORS[type] : CARD, () -> {
                pick.accept(n);
                for (int k = 0; k < all.size(); k++)
                    ((GradientDrawable) ((RippleDrawable) all.get(k).getBackground()).getDrawable(0))
                            .setColor(k == n ? COLORS[type] : CARD);
            }));
        }
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.addView(row);
        p.addView(h);
    }

    private void setup() {
        running = false;
        String[] rams = {"512", "1024", "2048", "3072"};
        int def = type == 0 ? 2 : 1;
        mem = Integer.parseInt(rams[def]);
        cpu = 0;
        LinearLayout p = page();
        p.setPadding(dp(20), dp(24), dp(20), dp(20));
        text(p, NAMES[type], 28, TEXT).setTypeface(Typeface.DEFAULT_BOLD);
        status = text(p, file("iso").exists() ? "ISO pronta para ligar." : "Nenhuma ISO escolhida.", 14, SOFT);
        button(p, "Escolher ISO", CARD, () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), type));
        chips(p, "Memória (MB)", rams, def, n -> mem = Integer.parseInt(rams[n]));
        if (type == 2) text(p, "Processador: PowerPC. ISOs de Mac para Intel ou Apple Silicon não funcionam.", 14, SOFT);
        else chips(p, "Arquitetura da ISO", new String[]{"x86_64", "ARM64", "x86 32", "ARM32", "RISC-V"}, 0, n -> cpu = n);
        int[] sizes = {0, 8, 16, 32, 64};
        disk = type == 0 ? 32 : 16;
        perf = 1;
        chips(p, "Disco virtual", new String[]{"Nenhum", "8 GB", "16 GB", "32 GB", "64 GB"}, type == 0 ? 3 : 2, n -> disk = sizes[n]);
        chips(p, "Desempenho", new String[]{"Leve", "Médio", "Máximo"}, 1, n -> perf = n);
        button(p, "Apagar disco virtual", CARD, () -> new AlertDialog.Builder(this)
                .setMessage("Apagar os discos de " + NAMES[type] + "? Tudo que foi instalado será perdido.")
                .setPositiveButton("Apagar", (d, w) -> {
                    for (String k : new String[]{"hd", "hd-arm64", "hd-arm32", "hd-riscv"}) file(k).delete();
                    say("Disco apagado.");
                }).setNegativeButton("Cancelar", null).show());
        if (type == 1) button(p, "Baixar amostra: TinyCore", CARD, () -> sample(
                "https://ftp.nl.freebsd.org/os/Linux/distr/tinycorelinux/17.x/x86/release/TinyCore-current.iso", false));
        if (type == 0 || type == 3) button(p, "Baixar amostra: ReactOS", CARD, () -> sample(
                "https://sourceforge.net/projects/reactos/files/ReactOS/0.4.15/ReactOS-0.4.15-release-1-gdbb43bbaeb2-x86-iso.zip/download", true));
        button(p, "Ligar", COLORS[type], () -> {
            if (busy) say("Aguarde o download ou a cópia terminar.");
            else if (file("iso").exists()) machine();
            else say("Escolha uma ISO primeiro.");
        });
        button(p, "Voltar", BG, this::home);
        scroll(p);
    }

    private void machine() {
        running = true;
        LinearLayout root = page(), bar = new LinearLayout(this), mouse = new LinearLayout(this), keys = new LinearLayout(this);
        HorizontalScrollView keyRow = new HorizontalScrollView(this), mouseRow = new HorizontalScrollView(this);
        keyRow.addView(keys);
        mouseRow.addView(mouse);
        keyRow.setVisibility(View.GONE);
        mouseRow.setVisibility(View.GONE);
        screen = new VncView(this);
        VncView view = screen;
        button(bar, "Sair", CARD, this::onBackPressed);
        button(bar, "Teclado", CARD, () -> {
            boolean show = keyRow.getVisibility() != View.VISIBLE;
            keyRow.setVisibility(show ? View.VISIBLE : View.GONE);
            InputMethodManager im = getSystemService(InputMethodManager.class);
            view.requestFocus();
            if (show) im.showSoftInput(view, 0);
            else im.hideSoftInputFromWindow(view.getWindowToken(), 0);
        });
        button(bar, "Mouse", CARD, () -> {
            view.touchpad = !view.touchpad;
            mouseRow.setVisibility(view.touchpad ? View.VISIBLE : View.GONE);
            view.invalidate();
        });
        String[] names = {"Esc","Tab","Ctrl","Alt","Shift","Win","↑","↓","←","→","Del","F2","F10","F12"};
        int[] syms = {0xff1b,0xff09,0xffe3,0xffe9,0xffe1,0xffeb,0xff52,0xff54,0xff51,0xff53,0xffff,0xffbf,0xffc7,0xffc9};
        for (int i = 0; i < names.length; i++) {
            int sym = syms[i];
            boolean mod = i >= 2 && i <= 4;
            button(keys, names[i], CARD, () -> { if (mod) view.hold(sym); else view.key(sym); });
        }
        button(keys, "Ctrl+Alt+Del", CARD, () -> { view.hold(0xffe3); view.hold(0xffe9); view.key(0xffff); });
        button(mouse, "Esquerdo", CARD, () -> view.click(1));
        button(mouse, "Direito", CARD, () -> view.click(4));
        button(mouse, "Arrastar", CARD, view::drag);
        button(mouse, "Rolar ↑", CARD, () -> view.click(8));
        button(mouse, "Rolar ↓", CARD, () -> view.click(16));
        root.addView(bar);
        status = text(root, "Iniciando…", 13, SOFT);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(mouseRow);
        root.addView(keyRow);
        setContentView(root);
        start(view);
    }

    @Override public void onBackPressed() {
        if (running) new AlertDialog.Builder(this).setMessage("Desligar a máquina e sair?")
                .setPositiveButton("Desligar", (d, w) -> { stopVm(); setup(); })
                .setNegativeButton("Continuar", null).show();
        else if (status != null) { status = null; home(); }
        else super.onBackPressed();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        type = req;
        File iso = file("iso"), part = new File(getFilesDir(), "iso.part");
        say("Copiando ISO…");
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(data.getData());
                 OutputStream out = new FileOutputStream(part)) {
                copy(in, out);
                if (!part.renameTo(iso)) throw new IOException("não foi possível salvar");
                say("ISO pronta para ligar.");
            } catch (IOException e) { say("Erro ao copiar: " + e.getMessage()); }
        }).start();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    private void sample(String url, boolean zipped) {
        if (busy) return;
        busy = true;
        int os = type;
        File iso = file("iso"), part = new File(getFilesDir(), "iso.part");
        say("Baixando… mantenha o app aberto.");
        new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setRequestProperty("User-Agent", "Wget/1.21");
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                try (InputStream raw = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    InputStream in = raw;
                    if (zipped) {
                        ZipInputStream z = new ZipInputStream(raw);
                        ZipEntry e;
                        do e = z.getNextEntry();
                        while (e != null && !e.getName().toLowerCase().endsWith(".iso"));
                        if (e == null) throw new IOException("o download não contém uma ISO");
                        in = z;
                    }
                    copy(in, out);
                }
                if (!part.renameTo(iso)) throw new IOException("não foi possível salvar");
                runOnUiThread(() -> { if (!running && type == os) setup(); });
            } catch (IOException e) { say("Falha no download: " + e.getMessage()); }
            finally { busy = false; }
        }).start();
    }

    private void start(VncView view) {
        boolean ppc = type == 2;
        int arch = ppc ? -1 : cpu, os = type, gb = disk, level = perf;
        boolean virt = arch == 1 || arch == 3 || arch == 4;
        int ramMb = ppc ? Math.min(mem, 1024) : arch == 2 || arch == 3 ? Math.min(mem, 2048) : mem;
        File iso = file("iso"), hd = file(arch == 1 ? "hd-arm64" : arch == 3 ? "hd-arm32" : arch == 4 ? "hd-riscv" : "hd");
        new Thread(() -> {
            try {
                File dir = new File(getFilesDir(), "qemu3"), ok = new File(dir, "ok");
                if (!ok.exists()) unpack(dir, ok);
                File sock = new File(getFilesDir(), "vnc.sock");
                sock.delete();
                if (gb > 0) try (RandomAccessFile f = new RandomAccessFile(hd, "rw")) {
                    if (f.length() < ((long) gb << 30)) f.setLength((long) gb << 30); // nunca encolhe
                }
                String name = ppc ? "ppc" : new String[]{"x86_64", "aarch64", "i386", "arm", "riscv64"}[arch];
                String share = dir + "/share/qemu/";
                File bin = new File(dir, "bin/qemu-system-" + name);
                bin.setExecutable(true);
                List<String> cmd = new ArrayList<>(Arrays.asList(bin.getPath(), "-L", share,
                        "-m", "" + ramMb, "-vnc", "unix:" + sock,
                        "-accel", (virt ? "tcg,thread=multi" : "tcg") + ",tb-size=" + (128 << level),
                        "-smp", "" + (ppc ? 1 : 1 << level),
                        "-nic", "user,model=" + (ppc ? "sungem" : virt ? "virtio-net-pci" : os == 0 ? "rtl8139" : "e1000")));
                if (ppc) Collections.addAll(cmd, "-M", "mac99,via=pmu", "-device", "usb-kbd", "-device", "usb-tablet",
                        "-cdrom", iso.getPath(), "-boot", "d");
                else if (virt) {
                    Collections.addAll(cmd, "-machine", arch == 4 ? "virt,acpi=off" : "virt",
                            "-device", "virtio-gpu-pci", "-device", "qemu-xhci",
                            "-device", "usb-kbd", "-device", "usb-tablet",
                            "-drive", "file=" + iso + ",format=raw,if=none,id=cd,media=cdrom,readonly=on",
                            "-device", "usb-storage,drive=cd,bootindex=0");
                    if (arch == 4) {
                        File vars = new File(getFilesDir(), "riscv-vars.fd");
                        if (!vars.exists()) try (InputStream in = new FileInputStream(share + "edk2-riscv-vars.fd");
                                OutputStream out = new FileOutputStream(vars)) { copy(in, out); }
                        Collections.addAll(cmd,
                                "-drive", "if=pflash,unit=0,format=raw,readonly=on,file=" + share + "edk2-riscv-code.fd",
                                "-drive", "if=pflash,unit=1,format=raw,file=" + vars);
                    } else Collections.addAll(cmd, "-cpu", arch == 1 ? "cortex-a72" : "cortex-a15",
                            "-bios", share + (arch == 1 ? "edk2-aarch64-code.fd" : "edk2-arm-code.fd"));
                } else Collections.addAll(cmd, "-cpu", arch == 2 ? "qemu32" : "qemu64",
                        "-vga", "std", "-usb", "-device", "usb-tablet",
                        "-cdrom", iso.getPath(), "-boot", "order=cd,once=d");
                if (gb > 0) Collections.addAll(cmd, "-drive", "file=" + hd + ",format=raw" + (virt ? ",if=virtio" : ""));
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.environment().put("LD_LIBRARY_PATH", dir + "/lib");
                File log = new File(getFilesDir(), "qemu.log");
                pb.redirectErrorStream(true).redirectOutput(log);
                if (screen != view || !running) return;
                Process p = vm = pb.start();
                for (int i = 0; i < 100 && !sock.exists() && p.isAlive(); i++) Thread.sleep(100);
                say("Ligado");
                view.connect(sock.getPath());
                int code = p.waitFor();
                String last = "";
                try (BufferedReader r = new BufferedReader(new FileReader(log))) {
                    for (String line; (line = r.readLine()) != null; ) last = line;
                }
                if (screen == view && running) say("Desligado (" + code + ") " + last);
            } catch (Exception e) { if (screen == view && running) say("Erro: " + e); }
        }).start();
    }

    private void unpack(File dir, File ok) throws IOException {
        say("Preparando o QEMU (só na primeira vez)…");
        try (ZipInputStream z = new ZipInputStream(getAssets().open("qemu.zip"))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                File f = new File(dir, e.getName());
                f.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(f)) { copy(z, out); }
            }
        }
        ok.createNewFile();
    }

    private void stopVm() { running = false; if (vm != null) vm.destroy(); }
    @Override protected void onDestroy() { stopVm(); super.onDestroy(); }
}
