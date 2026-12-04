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

public final class MainActivity extends Activity implements InputManager.InputDeviceListener {
    private final Handler ui = new Handler();
    private final ControllerInput input = new ControllerInput();
    private boolean showingSession;
    private EditText host, secret;
    private TextView network;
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
        new ReleaseUpdate(this, layout);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            Button background = new Button(this);
            background.setText("Configurar captura experimental");
            background.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                    .setMessage("A captura em segundo plano é opcional. Se o Android indicar configuração restrita, mantenha a proteção ativa e use o controle com o ConneX aberto em primeiro plano. Pressione um botão do controle no ConneX antes de minimizar. Durante a sessão em segundo plano, os eixos dos joysticks deixam de chegar a outros apps. Você pode desativar o serviço a qualquer momento.")
                    .setPositiveButton("Abrir acessibilidade", (dialog, which) ->
                            startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNegativeButton("Cancelar", null).show());
            layout.addView(background);
        }
        host = field(layout, "IPv4 do computador", prefs.getString("host", ""));
        secret = field(layout, "Chave do receptor", prefs.getString("key", ""));
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        swap = new CheckBox(this);
        swap.setText("Trocar A ↔ B e X ↔ Y");
        swap.setChecked(prefs.getBoolean("swap", false));
        swap.setOnCheckedChangeListener((box, checked) -> {
            input.clearState();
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
        toggle.setOnClickListener(v -> { if (SessionService.link == null) connect(); else disconnect(); });
        layout.setFocusableInTouchMode(true);
        layout.requestFocus();
        if (saved == null) acceptPair(getIntent());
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
        SessionService.start(this, new Link(ip, 28761, key, socket -> lan.bindSocket(socket)));
        input.sendCurrent();
        showSession(true);
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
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
        params.screenBrightness = SessionService.link != null && prefs.getBoolean("dim", false) ? 0.01f : -1f;
        getWindow().setAttributes(params);
    }

    private void disconnect() {
        SessionService.end(this);
        showSession(false);
    }

    private void showSession(boolean active) {
        showingSession = active;
        updateBrightness();
        toggle.setText(active ? "Desconectar" : "Conectar");
        host.setEnabled(!active);
        secret.setEnabled(!active);
        if (active) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            network.setText("Desconectado");
        }
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            Link link = SessionService.link;
            if (showingSession != (link != null)) showSession(link != null);
            if (link != null) network.setText(link.status);
            else if (SessionService.failure != null) network.setText(SessionService.failure);
            ui.postDelayed(this, 125);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        ((InputManager)getSystemService(Context.INPUT_SERVICE)).registerInputDeviceListener(this, ui);
        ui.post(refresh);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) input.clearState();
        SessionService.focused = focused;
        GamepadAccess.target = input.descriptor;
        GamepadAccess.sync();
    }

    @Override protected void onPause() {
        if (!GamepadAccess.armed()) input.clearState();
        ui.removeCallbacks(refresh);
        ((InputManager)getSystemService(Context.INPUT_SERVICE)).unregisterInputDeviceListener(this);
        SessionService.focused = false;
        GamepadAccess.target = input.descriptor;
        GamepadAccess.sync();
        super.onPause();
    }
    @Override public void onInputDeviceAdded(int id) {}
    @Override public void onInputDeviceChanged(int id) {
        input.changed(id);
    }
    @Override public void onInputDeviceRemoved(int id) {
        input.removed(id);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return (swap != null && input.key(e, swap.isChecked())) || super.dispatchKeyEvent(e);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        return input.motion(e) || super.onGenericMotionEvent(e);
    }
}