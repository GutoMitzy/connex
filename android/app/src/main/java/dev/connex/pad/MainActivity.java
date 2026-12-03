package dev.connex.pad;

import android.app.Activity;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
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
        scan.setOnClickListener(v -> new IntentIntegrator(this)
                .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE_TYPES)
                .setPrompt("Aponte para o QR do receptor ConneX")
                .setBeepEnabled(false)
                .initiateScan());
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
        network = label(layout, "Desconectado");
        diagnostic = label(layout, "");
        diagnostic.setTextIsSelectable(false);
        toggle.setOnClickListener(v -> { if (link == null) connect(); else disconnect(); });
        layout.setFocusableInTouchMode(true);
        layout.requestFocus();
        acceptPair(getIntent());
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result == null) return;
        String content = result.getContents();
        if (content == null) {
            network.setText("Leitura encerrada. Você também pode digitar os dados.");
            return;
        }
        network.setText("QR inválido. Leia o código exibido pelo receptor ConneX.");
        if (content.length() <= 512) acceptPair(new Intent(Intent.ACTION_VIEW, Uri.parse(content)));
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
        link = new Link(ip, 28761, key);
        link.publish(state);
        link.start();
        toggle.setText("Desconectar");
        host.setEnabled(false);
        secret.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void disconnect() {
        if (link != null) { link.finish(); link = null; }
        toggle.setText("Conectar");
        network.setText("Desconectado");
        host.setEnabled(true);
        secret.setEnabled(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (link != null) network.setText(link.status);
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

    private int axis(MotionEvent e, int primary, int fallback, boolean invert, boolean trigger) {
        InputDevice d = e.getDevice();
        InputDevice.MotionRange r = d.getMotionRange(primary, e.getSource());
        if (r == null && fallback >= 0) r = d.getMotionRange(fallback, e.getSource());
        if (r == null) return 0;
        float value = e.getAxisValue(r.getAxis());
        return trigger ? Mapping.trigger(value, r.getMin(), r.getMax()) : Mapping.stick(value, r.getMin(), r.getMax(), r.getFlat(), invert);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_MOVE || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || !select(e.getDevice()))
            return super.onGenericMotionEvent(e);
        state[1] = axis(e, MotionEvent.AXIS_X, -1, false, false);
        state[2] = axis(e, MotionEvent.AXIS_Y, -1, true, false);
        state[3] = axis(e, MotionEvent.AXIS_Z, MotionEvent.AXIS_RX, false, false);
        state[4] = axis(e, MotionEvent.AXIS_RZ, MotionEvent.AXIS_RY, true, false);
        analogLt = axis(e, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, false, true);
        analogRt = axis(e, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, false, true);
        hat = Mapping.hat(e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        publish();
        return true;
    }
}
