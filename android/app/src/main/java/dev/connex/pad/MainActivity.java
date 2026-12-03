package dev.connex.pad;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.barcode.common.Barcode;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.input.InputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.*;
import java.util.Arrays;
import java.util.Locale;

public final class MainActivity extends Activity implements InputManager.InputDeviceListener {
    private final Handler ui = new Handler();
    private final int[] state = new int[7];
    private int deviceId = -1, keys, hat, analogLt, analogRt;
    private boolean digitalLt, digitalRt;
    private String deviceName = "Pressione um botão do Pro Controller.";
    private Link link;
    private EditText host, secret;
    private TextView network, diagnostic;
    private Button toggle;
    private CheckBox swap;
    private SharedPreferences prefs;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        recordCrashes();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prefs = getSharedPreferences("pairing", MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        scroll.addView(layout);
        setContentView(scroll);
        TextView title = label(layout, "ConneX");
        title.setTextSize(30);
        label(layout, "Pareie o controle no Bluetooth do Android. Leia o QR do receptor ou preencha os campos.");
        Button scan = new Button(this);
        scan.setText("Ler QR Code");
        scan.setOnClickListener(v -> startScan());
        layout.addView(scan);
        host = field(layout, "IPv4 do computador", prefs.getString("host", ""));
        secret = field(layout, "Chave do receptor", prefs.getString("key", ""));
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        swap = new CheckBox(this);
        swap.setText("Trocar A ↔ B e X ↔ Y");
        swap.setChecked(prefs.getBoolean("swap", false));
        swap.setOnCheckedChangeListener((box, checked) -> {
            clearState();
            prefs.edit().putBoolean("swap", checked).apply();
        });
        layout.addView(swap);
        toggle = new Button(this);
        toggle.setText("Conectar");
        layout.addView(toggle);
        CheckBox dim = new CheckBox(this);
        dim.setText("Usar brilho mínimo durante a transmissão");
        dim.setChecked(prefs.getBoolean("dim", false));
        dim.setOnCheckedChangeListener((box, checked) -> {
            prefs.edit().putBoolean("dim", checked).apply();
            updateBrightness();
        });
        layout.addView(dim);
        network = label(layout, "Desconectado");
        diagnostic = label(layout, "");
        diagnostic.setTextIsSelectable(false);
        toggle.setOnClickListener(v -> { if (link == null) connect(); else disconnect(); });
        layout.setFocusableInTouchMode(true);
        layout.requestFocus();
        acceptPair(getIntent());
        showLastCrash();
    }

    private static boolean crashRecorderInstalled;

    private void recordCrashes() {
        if (crashRecorderInstalled) return;
        crashRecorderInstalled = true;
        final Context app = getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                java.io.StringWriter text = new java.io.StringWriter();
                error.printStackTrace(new java.io.PrintWriter(text));
                String trace = text.toString();
                app.getSharedPreferences("crash", MODE_PRIVATE).edit()
                        .putString("last", trace.substring(0, Math.min(trace.length(), 3000))).commit();
            } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    /** O app bloqueia capturas de tela; por isso o erro é mostrado resumido e copiado para colar no suporte. */
    private void showLastCrash() {
        SharedPreferences crash = getSharedPreferences("crash", MODE_PRIVATE);
        String trace = crash.getString("last", null);
        if (trace == null) return;
        crash.edit().clear().apply();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("ConneX erro", trace));
        network.setText("O app fechou com erro da última vez (detalhes copiados para a área de transferência):\n"
                + trace.substring(0, Math.min(trace.length(), 400)));
    }

    private void startScan() {
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE).build();
        GmsBarcodeScanning.getClient(this, options).startScan()
                .addOnSuccessListener(code -> {
                    String value = code.getRawValue();
                    network.setText("QR inválido. Leia o código do receptor.");
                    if (value != null && value.length() <= 512) {
                        acceptPair(new Intent(Intent.ACTION_VIEW, Uri.parse(value)));
                    }
                })
                .addOnCanceledListener(() -> network.setText("Leitura cancelada."))
                .addOnFailureListener(error -> network.setText(
                        "Leitor indisponível. Confira o Google Play Services ou use a câmera externa."));
    }

    private TextView label(LinearLayout layout, String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(16);
        view.setPadding(0, 8, 0, 8);
        layout.addView(view);
        return view;
    }

    private EditText field(LinearLayout layout, String hint, String value) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setText(value);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        layout.addView(edit);
        return edit;
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); acceptPair(intent); }
    private void acceptPair(Intent intent) {
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null || !"connex".equals(uri.getScheme()) || !"pair".equals(uri.getHost())) return;
        String ip = uri.getQueryParameter("host"), key = uri.getQueryParameter("key");
        if (!validIp(ip) || !localDestination(ip) || key == null || !key.matches("[a-fA-F0-9]{32}")) return;
        disconnect();
        host.setText(ip);
        secret.setText(key);
        network.setText("Dados do QR preenchidos. Toque em Conectar.");
    }

    private static boolean validIp(String ip) {
        if (ip == null || !ip.matches("([0-9]{1,3}\\.){3}[0-9]{1,3}")) return false;
        for (String part : ip.split("\\.")) if (Integer.parseInt(part) > 255) return false;
        return true;
    }

    private static boolean localDestination(String ip) {
        String[] octets = ip.split("[.]");
        int first = Integer.parseInt(octets[0]), second = Integer.parseInt(octets[1]);
        return first == 10 || (first == 192 && second == 168)
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 169 && second == 254);
    }

    private void connect() {
        String ip = host.getText().toString().trim();
        String value = secret.getText().toString().trim();
        if (!validIp(ip) || !localDestination(ip)) { host.setError("Informe o IPv4 privado do receptor na rede local."); return; }
        byte[] key;
        try { key = Wire.hexKey(value); } catch (IllegalArgumentException e) { secret.setError(e.getMessage()); return; }
        prefs.edit().putString("host", ip).putString("key", value).apply();
        Network lan = localNetwork(ip);
        if (lan == null) {
            network.setText("Nenhuma rede Wi-Fi ou Ethernet ativa. Selecione a rede do PC.");
            return;
        }
        link = new Link(ip, 28761, key, socket -> lan.bindSocket(socket));
        link.publish(state);
        link.start();
        toggle.setText("Desconectar");
        host.setEnabled(false);
        secret.setEnabled(false);
        updateBrightness();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** Com dados móveis ativos e Wi-Fi sem internet, o Android pode mandar o UDP pela operadora. Fixa a rota na rede do PC. */
    private Network localNetwork(String ip) {
        ConnectivityManager manager = (ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        String[] parts = ip.split("[.]");
        byte[] target = new byte[4];
        for (int i = 0; i < 4; i++) target[i] = (byte)Integer.parseInt(parts[i]);
        Network fallback = null;
        for (Network candidate : manager.getAllNetworks()) {
            android.net.NetworkCapabilities caps = manager.getNetworkCapabilities(candidate);
            if (caps == null || (!caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
                    || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) continue;
            if (fallback == null || candidate.equals(manager.getActiveNetwork())) fallback = candidate;
            LinkProperties properties = manager.getLinkProperties(candidate);
            if (properties != null) for (LinkAddress address : properties.getLinkAddresses())
                if (sameSubnet(address, target)) return candidate;
        }
        return fallback;
    }

    private static boolean sameSubnet(LinkAddress address, byte[] target) {
        byte[] mine = address.getAddress().getAddress();
        if (mine.length != 4) return false;
        int bits = address.getPrefixLength();
        for (int i = 0; i < 4 && bits > 0; i++, bits -= 8) {
            int mask = bits >= 8 ? 0xFF : (0xFF << (8 - bits)) & 0xFF;
            if ((mine[i] & mask) != (target[i] & mask)) return false;
        }
        return true;
    }

    private void updateBrightness() {
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = link != null && prefs.getBoolean("dim", false) ? 0.01f : -1f;
        getWindow().setAttributes(params);
    }

    private void disconnect() {
        if (link != null) { link.finish(); link = null; }
        updateBrightness();
        toggle.setText("Conectar");
        network.setText("Desconectado");
        host.setEnabled(true);
        secret.setEnabled(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (link != null) {
                String message = link.status;
                if (!link.isAlive()) disconnect();
                network.setText(message);
            }
            StringBuilder buttons = new StringBuilder();
            int[] bits = {4096,8192,16384,32768,256,512,16,32,64,128,1,2,4,8};
            String[] names = {"A","B","X","Y","LB","RB","Start","Back","L3","R3","↑","↓","←","→"};
            for (int i=0; i<bits.length; i++) if ((state[0]&bits[i]) != 0) buttons.append(names[i]).append(' ');
            diagnostic.setText(String.format(Locale.getDefault(), "%s\nBotões Xbox: %s\nE (%d, %d)   D (%d, %d)\nLT %d   RT %d",
                    deviceName, buttons.length() == 0 ? "—" : buttons.toString(), state[1],state[2],state[3],state[4],state[5],state[6]));
            ui.postDelayed(this, 125);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        ((InputManager)getSystemService(Context.INPUT_SERVICE)).registerInputDeviceListener(this, ui);
        ui.post(refresh);
    }
    @Override protected void onPause() {
        clearState();
        disconnect();
        ui.removeCallbacks(refresh);
        ((InputManager)getSystemService(Context.INPUT_SERVICE)).unregisterInputDeviceListener(this);
        super.onPause();
    }
    @Override public void onInputDeviceAdded(int id) {}
    @Override public void onInputDeviceChanged(int id) {
        if (deviceId == id) clearState();
    }
    @Override public void onInputDeviceRemoved(int id) {
        if (deviceId == id) {
            clearState();
            deviceId = -1;
            deviceName = "Controle desconectado. Pressione um botão após reconectar.";
        }
    }

    private boolean select(InputDevice device) {
        if (device == null || device.isVirtual() || (!device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                && !device.supportsSource(InputDevice.SOURCE_JOYSTICK))) return false;
        if (deviceId >= 0 && InputDevice.getDevice(deviceId) == null) { clearState(); deviceId = -1; }
        if (deviceId == -1) { deviceId = device.getId(); deviceName = device.getName(); }
        return deviceId == device.getId();
    }
    private void clearState() {
        keys = hat = analogLt = analogRt = 0;
        digitalLt = digitalRt = false;
        Arrays.fill(state, 0);
        publish();
    }
    private void publish() {
        state[0] = keys | hat;
        state[5] = digitalLt ? 255 : analogLt;
        state[6] = digitalRt ? 255 : analogRt;
        if (link != null) link.publish(state);
    }

    private int button(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: return swap.isChecked() ? 8192 : 4096;
            case KeyEvent.KEYCODE_BUTTON_B: return swap.isChecked() ? 4096 : 8192;
            case KeyEvent.KEYCODE_BUTTON_X: return swap.isChecked() ? 32768 : 16384;
            case KeyEvent.KEYCODE_BUTTON_Y: return swap.isChecked() ? 16384 : 32768;
            case KeyEvent.KEYCODE_BUTTON_L1: return 256;
            case KeyEvent.KEYCODE_BUTTON_R1: return 512;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return 64;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return 128;
            case KeyEvent.KEYCODE_BUTTON_START: return 16;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return 32;
            case KeyEvent.KEYCODE_DPAD_UP: return 1;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 2;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 4;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 8;
            default: return 0;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (swap == null || (e.getAction() != KeyEvent.ACTION_DOWN && e.getAction() != KeyEvent.ACTION_UP)) return super.dispatchKeyEvent(e);
        int mask = button(code);
        if ((mask == 0 && code != KeyEvent.KEYCODE_BUTTON_L2 && code != KeyEvent.KEYCODE_BUTTON_R2) || !select(e.getDevice())) return super.dispatchKeyEvent(e);
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BUTTON_L2) digitalLt = down;
        else if (code == KeyEvent.KEYCODE_BUTTON_R2) digitalRt = down;
        else if (down) keys |= mask;
        else keys &= ~mask;
        publish();
        return true;
    }

    private int axis(MotionEvent e, int history, int primary, int fallback, boolean invert, boolean trigger) {
        InputDevice d = e.getDevice();
        InputDevice.MotionRange r = d.getMotionRange(primary, e.getSource());
        if (r == null && fallback >= 0) r = d.getMotionRange(fallback, e.getSource());
        if (r == null) return 0;
        float value = sample(e, history, r.getAxis());
        return trigger ? Mapping.trigger(value, r.getMin(), r.getMax()) : Mapping.stick(value, r.getMin(), r.getMax(), r.getFlat(), invert);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_MOVE || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || !select(e.getDevice()))
            return super.onGenericMotionEvent(e);
        for (int i = 0; i < e.getHistorySize(); i++) publishMotion(e, i);
        publishMotion(e, -1);
        return true;
    }

    private static float sample(MotionEvent e, int history, int axis) {
        return history < 0 ? e.getAxisValue(axis) : e.getHistoricalAxisValue(axis, history);
    }

    private void publishMotion(MotionEvent e, int history) {
        state[1] = axis(e, history, MotionEvent.AXIS_X, -1, false, false);
        state[2] = axis(e, history, MotionEvent.AXIS_Y, -1, true, false);
        state[3] = axis(e, history, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX, false, false);
        state[4] = axis(e, history, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY, true, false);
        analogLt = axis(e, history, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, false, true);
        analogRt = axis(e, history, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, false, true);
        hat = Mapping.hat(sample(e, history, MotionEvent.AXIS_HAT_X), sample(e, history, MotionEvent.AXIS_HAT_Y));
        publish();
    }
}
