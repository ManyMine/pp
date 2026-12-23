package app.emuiso;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    private Process vm;
    private VncView screen;
    private HorizontalScrollView keysScroll;
    private TextView status;
    private Spinner ram, arch;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this), bar = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        button(bar, "ISO", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1));
        button(bar, "Ligar", this::start);
        button(bar, "Parar", this::stop);
        arch = new Spinner(this);
        arch.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"x86_64", "ARM64"}));
        bar.addView(arch);
        LinearLayout keys = new LinearLayout(this), mouse = new LinearLayout(this);
        button(bar, "Teclado", () -> {
            boolean show = keysScroll.getVisibility() != View.VISIBLE;
            keysScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            InputMethodManager im = getSystemService(InputMethodManager.class);
            screen.requestFocus();
            if (show) im.showSoftInput(screen, 0);
            else im.hideSoftInputFromWindow(screen.getWindowToken(), 0);
        });
        button(bar, "Mouse", () -> {
            screen.touchpad = !screen.touchpad;
            mouse.setVisibility(screen.touchpad ? View.VISIBLE : View.GONE);
            screen.invalidate();
        });
        String[] names = {"Esc","Tab","Ctrl","Alt","Shift","Win","↑","↓","←","→","Del","F2","F10","F12"};
        int[] syms = {0xff1b,0xff09,0xffe3,0xffe9,0xffe1,0xffeb,0xff52,0xff54,0xff51,0xff53,0xffff,0xffbf,0xffc7,0xffc9};
        for (int i = 0; i < names.length; i++) {
            int sym = syms[i];
            // Ctrl, Alt e Shift ficam presos até a próxima tecla
            boolean mod = i >= 2 && i <= 4;
            button(keys, names[i], () -> { if (mod) screen.hold(sym); else screen.key(sym); });
        }
        button(keys, "Ctrl+Alt+Del", () -> { screen.hold(0xffe3); screen.hold(0xffe9); screen.key(0xffff); });
        button(mouse, "Esquerdo", () -> screen.click(1));
        button(mouse, "Direito", () -> screen.click(4));
        button(mouse, "Arrastar", () -> screen.drag());
        button(mouse, "Rolar ↑", () -> screen.click(8));
        button(mouse, "Rolar ↓", () -> screen.click(16));
        ram = new Spinner(this);
        ram.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"256", "512", "1024", "2048"}));
        ram.setSelection(1);
        bar.addView(ram);
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.addView(bar);
        status = new TextView(this);
        status.setText("Escolha uma ISO. RAM em MB.");
        screen = new VncView(this);
        keysScroll = new HorizontalScrollView(this);
        keysScroll.addView(keys);
        keysScroll.setVisibility(View.GONE);
        mouse.setVisibility(View.GONE);
        root.addView(sc);
        root.addView(status);
        root.addView(screen, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(mouse);
        root.addView(keysScroll);
        setContentView(root);
    }

    private void button(LinearLayout bar, String text, Runnable r) {
        Button x = new Button(this);
        x.setText(text);
        x.setOnClickListener(v -> r.run());
        bar.addView(x);
    }

    private void say(String s) { runOnUiThread(() -> status.setText(s)); }
    private File iso() { return new File(getFilesDir(), "disco.iso"); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        stop();
        say("Copiando ISO…");
        new Thread(() -> {
            File part = new File(getFilesDir(), "iso.part");
            try (InputStream in = getContentResolver().openInputStream(data.getData());
                 OutputStream out = new FileOutputStream(part)) {
                copy(in, out);
                if (!part.renameTo(iso())) throw new IOException("não foi possível salvar");
                say("ISO pronta. Toque em Ligar.");
            } catch (IOException e) { say("Erro ao copiar: " + e.getMessage()); }
        }).start();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    private void start() {
        if (vm != null && vm.isAlive()) return;
        if (!iso().exists()) { say("Escolha uma ISO primeiro."); return; }
        String mem = (String) ram.getSelectedItem();
        boolean arm = arch.getSelectedItemPosition() == 1;
        say("Iniciando…");
        new Thread(() -> {
            try {
                File dir = new File(getFilesDir(), "qemu"), ok = new File(dir, "ok");
                if (!ok.exists()) unpack(dir, ok);
                File sock = new File(getFilesDir(), "vnc.sock"), hd = new File(getFilesDir(), arm ? "hd-arm64.img" : "hd.img");
                sock.delete();
                if (!hd.exists()) try (RandomAccessFile f = new RandomAccessFile(hd, "rw")) {
                    f.setLength(8L << 30); // HD esparso de 8 GB
                }
                File bin = new File(dir, "bin/qemu-system-" + (arm ? "aarch64" : "x86_64"));
                bin.setExecutable(true);
                java.util.List<String> cmd = new java.util.ArrayList<>(java.util.Arrays.asList(
                        bin.getPath(), "-L", dir + "/share/qemu", "-m", mem, "-smp", "2",
                        "-accel", "tcg,thread=multi", "-nic", "user,model=" + (arm ? "virtio-net-pci" : "e1000"),
                        "-vnc", "unix:" + sock));
                java.util.Collections.addAll(cmd, arm ? new String[]{
                        "-machine", "virt", "-cpu", "cortex-a72",
                        "-bios", dir + "/share/qemu/edk2-aarch64-code.fd",
                        "-device", "virtio-gpu-pci", "-device", "qemu-xhci",
                        "-device", "usb-kbd", "-device", "usb-tablet",
                        "-drive", "file=" + iso() + ",format=raw,if=none,id=cd,media=cdrom,readonly=on",
                        "-device", "usb-storage,drive=cd,bootindex=0",
                        "-drive", "file=" + hd + ",format=raw,if=virtio"
                } : new String[]{
                        "-cpu", "qemu64", "-vga", "std", "-usb", "-device", "usb-tablet",
                        "-cdrom", iso().getPath(), "-boot", "d",
                        "-drive", "file=" + hd + ",format=raw"
                });
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.environment().put("LD_LIBRARY_PATH", dir + "/lib");
                File log = new File(getFilesDir(), "qemu.log");
                pb.redirectErrorStream(true).redirectOutput(log);
                Process p = vm = pb.start();
                for (int i = 0; i < 100 && !sock.exists() && p.isAlive(); i++) Thread.sleep(100);
                say("Ligado");
                screen.connect(sock.getPath());
                int code = p.waitFor();
                try (BufferedReader r = new BufferedReader(new FileReader(log))) {
                    String last = "", line;
                    while ((line = r.readLine()) != null) last = line;
                    say("Desligado (" + code + ") " + last);
                }
            } catch (Exception e) { say("Erro: " + e); }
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

    private void stop() { if (vm != null) vm.destroy(); }
    @Override protected void onDestroy() { stop(); super.onDestroy(); }
}
