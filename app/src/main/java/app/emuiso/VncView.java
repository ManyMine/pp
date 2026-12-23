package app.emuiso;
import android.content.Context;
import android.graphics.*;
import android.net.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import java.io.*;
import java.util.concurrent.*;

/** Cliente VNC mínimo (RFB 3.8, pixels crus) ligado ao QEMU por socket local. */
public class VncView extends View {
    private Bitmap bmp;
    private DataOutputStream out;
    private final Rect dst = new Rect();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();

    boolean touchpad;
    private float cx, cy, lastX, lastY, moved;
    private int held;
    private final java.util.List<Integer> mods = new java.util.ArrayList<>();

    private void pointer(int mask) {
        int x = (int) cx, y = (int) cy;
        send(5, mask, x >> 8, x, y >> 8, y);
        postInvalidate();
    }
    void click(int button) { pointer(held | button); pointer(held); }
    void drag() { held ^= 1; pointer(held); }

    private void move(float x, float y) {
        Bitmap b = bmp;
        cx = Math.max(0, Math.min(b.getWidth() - 1, x));
        cy = Math.max(0, Math.min(b.getHeight() - 1, y));
    }

    private void raw(int sym, int down) { send(4, down, 0, 0, sym >>> 24, sym >> 16, sym >> 8, sym); }
    void hold(int sym) { raw(sym, 1); mods.add(sym); }

    public VncView(Context c) { super(c); setFocusableInTouchMode(true); }

    void connect(String path) throws IOException {
        try (LocalSocket s = new LocalSocket()) {
            s.connect(new LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM));
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
            DataOutputStream o = new DataOutputStream(s.getOutputStream());
            in.readFully(new byte[12]);
            o.writeBytes("RFB 003.008\n");
            in.readFully(new byte[in.readUnsignedByte()]);
            o.writeByte(1);              // sem senha: o socket é privado do app
            in.readInt();
            o.writeByte(1);
            int w = in.readUnsignedShort(), h = in.readUnsignedShort();
            in.readFully(new byte[16]);
            in.readFully(new byte[in.readInt()]);
            // 32 bpp na ordem de bytes do Bitmap (R,G,B,X)
            o.write(new byte[]{0,0,0,0, 32,24,0,1, 0,(byte)255, 0,(byte)255, 0,(byte)255, 0,8,16, 0,0,0});
            o.write(new byte[]{2,0, 0,2, 0,0,0,0, -1,-1,-1,33}); // Raw e DesktopSize
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            out = o;
            request(false);
            while (true) {
                int type = in.readUnsignedByte();
                if (type == 2) continue;
                if (type == 3) { in.readFully(new byte[3]); in.readFully(new byte[in.readInt()]); continue; }
                if (type != 0) throw new IOException("mensagem VNC " + type);
                in.readByte();
                boolean resized = false;
                for (int n = in.readUnsignedShort(); n > 0; n--) {
                    int x = in.readUnsignedShort(), y = in.readUnsignedShort();
                    int rw = in.readUnsignedShort(), rh = in.readUnsignedShort();
                    if (in.readInt() == -223) {
                        bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                        resized = true;
                        continue;
                    }
                    if (rw == 0 || rh == 0) continue;
                    byte[] px = new byte[rw * rh * 4];
                    in.readFully(px);
                    for (int i = 3; i < px.length; i += 4) px[i] = -1;
                    Bitmap part = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                    part.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px));
                    new Canvas(bmp).drawBitmap(part, x, y, null);
                }
                postInvalidate();
                try { Thread.sleep(16); } catch (InterruptedException e) { return; }
                request(!resized);
            }
        } catch (EOFException ignored) {
        } finally { out = null; }
    }

    private void request(boolean incremental) {
        Bitmap b = bmp;
        send(3, incremental ? 1 : 0, 0, 0, b.getWidth() >> 8, b.getWidth(), b.getHeight() >> 8, b.getHeight());
    }

    private void send(int... v) {
        DataOutputStream o = out;
        if (o == null) return;
        byte[] m = new byte[v.length];
        for (int i = 0; i < v.length; i++) m[i] = (byte) v[i];
        sender.execute(() -> { try { o.write(m); } catch (IOException ignored) {} });
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(Color.BLACK);
        Bitmap b = bmp;
        if (b == null) return;
        float s = Math.min((float) getWidth() / b.getWidth(), (float) getHeight() / b.getHeight());
        int w = (int) (b.getWidth() * s), h = (int) (b.getHeight() * s);
        dst.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        c.drawBitmap(b, null, dst, null);
        if (touchpad) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float px = dst.left + cx * s, py = dst.top + cy * s;
            p.setColor(Color.WHITE);
            c.drawCircle(px, py, 8, p);
            p.setColor(Color.BLACK);
            c.drawCircle(px, py, 4, p);
        }
    }

    private boolean isMouse(InputEvent e) { return e.isFromSource(InputDevice.SOURCE_MOUSE); }

    private void absolute(MotionEvent e) {
        move((e.getX() - dst.left) * bmp.getWidth() / dst.width(),
             (e.getY() - dst.top) * bmp.getHeight() / dst.height());
    }

    private int buttons(MotionEvent e) {
        int s = e.getButtonState();
        return (s & 1) | ((s & 2) != 0 ? 4 : 0) | ((s & 4) != 0 ? 2 : 0);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null || dst.isEmpty()) return true;
        int a = e.getActionMasked();
        boolean up = a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL;
        if (isMouse(e)) {
            absolute(e);
            pointer(up ? 0 : buttons(e));
        } else if (touchpad) {
            // arraste move o cursor; toque curto clica
            if (a == MotionEvent.ACTION_DOWN) moved = 0;
            else {
                float dx = e.getX() - lastX, dy = e.getY() - lastY, s = (float) bmp.getWidth() / dst.width();
                moved += Math.abs(dx) + Math.abs(dy);
                move(cx + dx * s, cy + dy * s);
                pointer(held);
                if (a == MotionEvent.ACTION_UP && moved < 20) click(1);
            }
            lastX = e.getX();
            lastY = e.getY();
        } else {
            absolute(e);
            pointer(up ? 0 : e.getPointerCount() > 1 ? 4 : 1);
        }
        return true;
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (bmp == null || dst.isEmpty() || !isMouse(e)) return super.onGenericMotionEvent(e);
        absolute(e);
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL)
            click(e.getAxisValue(MotionEvent.AXIS_VSCROLL) > 0 ? 8 : 16);
        else pointer(buttons(e));
        return true;
    }

    void key(int sym) {
        boolean shift = sym < 128 && (Character.isUpperCase(sym) || "~!@#$%^&*()_+{}|:\"<>?".indexOf(sym) >= 0);
        if (shift) raw(0xffe1, 1);
        raw(sym, 1);
        raw(sym, 0);
        if (shift) raw(0xffe1, 0);
        for (int m : mods) raw(m, 0);
        mods.clear();
    }

    private int keysym(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_ENTER: return 0xff0d;
            case KeyEvent.KEYCODE_DEL: return 0xff08;
            case KeyEvent.KEYCODE_FORWARD_DEL: return 0xffff;
            case KeyEvent.KEYCODE_TAB: return 0xff09;
            case KeyEvent.KEYCODE_ESCAPE: return 0xff1b;
            case KeyEvent.KEYCODE_DPAD_UP: return 0xff52;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0xff54;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0xff51;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0xff53;
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return 0xffe1;
            case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT: return 0xffe3;
            case KeyEvent.KEYCODE_ALT_LEFT: case KeyEvent.KEYCODE_ALT_RIGHT: return 0xffe9;
            case KeyEvent.KEYCODE_META_LEFT: return 0xffeb;
        }
        if (code >= KeyEvent.KEYCODE_F1 && code <= KeyEvent.KEYCODE_F12)
            return 0xffbe + code - KeyEvent.KEYCODE_F1;
        // ignora Ctrl/Alt ao obter a letra (Ctrl+C etc.)
        return e.getUnicodeChar(e.getMetaState() & (KeyEvent.META_SHIFT_MASK | KeyEvent.META_CAPS_LOCK_ON));
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK && isMouse(e)) return true;
        int sym = keysym(code, e);
        if (sym == 0) return super.onKeyDown(code, e);
        raw(sym, 1);
        return true;
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        int sym = keysym(code, e);
        if (sym == 0) return super.onKeyUp(code, e);
        raw(sym, 0);
        return true;
    }

    @Override public InputConnection onCreateInputConnection(EditorInfo info) {
        info.inputType = InputType.TYPE_NULL;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence t, int pos) {
                t.toString().codePoints().forEach(c -> key(c == '\n' ? 0xff0d : c < 256 ? c : 0x01000000 | c));
                return true;
            }
            @Override public boolean deleteSurroundingText(int before, int after) {
                key(0xff08);
                return true;
            }
        };
    }
}
