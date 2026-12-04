package dev.connex.pad;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Scanner;

final class ReleaseUpdate {
    private final Activity activity;
    private final Button button;
    private boolean privateRelease;
    private File ready;
    private static final String NAME = "ConneX-Android.apk";
    private static final String REPO = "GutoMitzy/connex";

    ReleaseUpdate(Activity activity, LinearLayout layout) {
        this.activity = activity;
        button = new Button(activity);
        layout.addView(button);
        button.setOnClickListener(v -> { if (privateRelease) activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + REPO + "/releases"))); else if (ready == null) check(); else install(); });
        check();
    }

    private static InputStream open(String url) throws IOException {
        URLConnection c = new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "ConneX");
        if (url.startsWith("https://api.github.com/") && ((HttpURLConnection)c).getResponseCode() == 404) {
            ((HttpURLConnection)c).disconnect();
            throw new PrivateReleases();
        }
        return c.getInputStream();
    }

    private static final class PrivateReleases extends IOException {}

    private static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int n = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (n != 0) return n;
        }
        return 0;
    }

    private void check() {
        button.setEnabled(false);
        button.setText("Verificando atualizações…");
        new Thread(() -> {
            String message;
            File result = null;
            try {
                String best = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
                JSONObject asset = null;
                String download = null;
                try (Scanner scanner = new Scanner(open("https://api.github.com/repos/" + REPO + "/releases?per_page=100"), "UTF-8")) {
                    JSONArray releases = new JSONArray(scanner.useDelimiter("\\A").next());
                    for (int i = 0; i < releases.length(); i++) {
                        JSONObject release = releases.getJSONObject(i);
                        String tag = release.getString("tag_name");
                        if (release.optBoolean("draft") || !tag.matches("v[0-9]+\\.[0-9]+\\.[0-9]+-prototipo")) continue;
                        String version = tag.substring(1, tag.indexOf('-'));
                        if (compare(version, best) <= 0) continue;
                        JSONArray assets = release.getJSONArray("assets");
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject candidate = assets.getJSONObject(j);
                            if (NAME.equals(candidate.getString("name"))) {
                                best = version;
                                asset = candidate;
                                download = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + NAME;
                            }
                        }
                    }
                }
                if (asset != null) {
                    File dir = new File(activity.getCacheDir(), "updates");
                    dir.mkdirs();
                    File file = File.createTempFile("connex-", ".apk", dir);
                    try {
                        MessageDigest hash = MessageDigest.getInstance("SHA-256");
                        try (InputStream in = open(download); OutputStream out = new FileOutputStream(file)) {
                            byte[] buffer = new byte[32768];
                            int n;
                            while ((n = in.read(buffer)) != -1) { hash.update(buffer, 0, n); out.write(buffer, 0, n); }
                        }
                        StringBuilder digest = new StringBuilder("sha256:");
                        for (byte b : hash.digest()) digest.append(String.format("%02x", b & 255));
                        if (file.length() != asset.getLong("size") || !digest.toString().equals(asset.getString("digest")))
                            throw new IOException("Arquivo inválido");
                        result = file;
                    } finally { if (result == null) file.delete(); }
                }
                message = result == null ? "Versão atual · verificar novamente" : "Instalar ConneX " + best;
            } catch (PrivateReleases e) {
                activity.runOnUiThread(() -> { privateRelease = true; button.setText("Abrir releases · entrar no GitHub"); button.setEnabled(true); });
                return;
            } catch (Exception e) { message = "Tentar novamente · " + e.getClass().getSimpleName() + ": " + e.getLocalizedMessage(); }
            final String label = message;
            final File apk = result;
            activity.runOnUiThread(() -> { ready = apk; button.setText(label); button.setEnabled(true); });
        }).start();
    }

    private void install() {
        if (SessionService.link != null) {
            Toast.makeText(activity, "Encerre a conexão para atualizar.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
            return;
        }
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", ready);
        activity.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}
