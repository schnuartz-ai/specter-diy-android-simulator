
package com.clavastack.specternfc;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.graphics.Color;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import org.json.JSONArray;
import android.content.Intent;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

public final class ReaderActivity extends Activity {
    private static final String ORIGIN = "https://schnuartz-laptop.tail94bbc7.ts.net:8444";
    private static final String PAGE = ORIGIN + "/ab/?android-nfc=1";
    private static final String SELECT_MEMORY_CARD = "00a4040006b00b5111cb01";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private NfcAdapter adapter;
    private WebView web;
    private WebMessagePort port;
    private Button toggle;
    private TextView status;
    private volatile IsoDep card;
    private volatile boolean enabled;
    private boolean connectedToPage;
    private boolean appletSelected;
    private static final int OPEN_PSBT = 1;
    private static final int SAVE_PSBT = 2;
    private static final int MAX_FILE_SIZE = 1024 * 1024;
    private final CableConnection cable = new CableConnection();
    private Button media;
    private boolean simulatorReady;
    private boolean usbEnabled;
    private boolean cableActive;
    private byte[] pendingExport;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        adapter = NfcAdapter.getDefaultAdapter(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(12, 26, 39));
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setPadding(12, 4, 12, 0);
        toggle = new Button(this);
        toggle.setText("NFC einschalten");
        toggle.setEnabled(false);
        toggle.setOnClickListener(v -> {
            if (enabled) {
                stopReader();
            } else if (adapter == null) {
                status.setText("Dieses Handy hat keinen NFC-Leser.");
            } else if (!adapter.isEnabled()) {
                startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
            } else {
                enabled = true;
                toggle.setText("NFC ausschalten");
                status.setText("Specter Java Card ans Handy halten.");
                adapter.enableReaderMode(this, this::onTag,
                        NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B |
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
            }
        });
        status = new TextView(this);
        status.setText("Simulator wird geladen …");
        status.setTextColor(Color.rgb(215, 227, 242));
        status.setPadding(16, 0, 16, 8);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !PAGE.equals(request.getUrl().toString());
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (PAGE.equals(url)) connectPage(0);
            }
        });
        media = new Button(this);
        media.setText("SD und Kabel");
        media.setEnabled(false);
        media.setOnClickListener(v -> showMedia());
        toolbar.addView(toggle, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(media, new LinearLayout.LayoutParams(0, -2, 1));
        layout.addView(toolbar);
        layout.addView(status);
        layout.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        web.loadUrl(PAGE);
    }

    private void connectPage(int attempt) {
        if (isFinishing() || !PAGE.equals(web.getUrl())) return;
        web.evaluateJavascript("window.specterAndroidNfcReady === true", result -> {
            if (!"true".equals(result)) {
                if (attempt < 50) web.postDelayed(() -> connectPage(attempt + 1), 200);
                else status.setText("Vorschau nicht erreichbar. Tailscale prüfen und die App erneut öffnen.");
                return;
            }
            if (port != null) port.close();
            WebMessagePort[] channel = web.createWebMessageChannel();
            port = channel[0];
            port.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                @Override public void onMessage(WebMessagePort endpoint, WebMessage message) {
                    receive(endpoint, message.getData());
                }
            });
            web.postWebMessage(new WebMessage("specter-android-nfc-v1",
                    new WebMessagePort[] {channel[1]}), Uri.parse(ORIGIN));
        });
    }

    private void receive(WebMessagePort endpoint, String message) {
        try {
            JSONObject data = new JSONObject(message);
            if ("ready".equals(data.optString("type"))) {
                connectedToPage = true;
                toggle.setEnabled(true);
                status.setText("Specter A startet …");
            } else if ("simulator-ready".equals(data.optString("type"))) {
                simulatorReady = data.optBoolean("ready");
                media.setEnabled(simulatorReady);
                if (simulatorReady && !enabled && !cableActive) status.setText("Specter A bereit");
            } else if ("usb-ready".equals(data.optString("type"))) {
                usbEnabled = data.optBoolean("enabled");
                if (!usbEnabled && cableActive) disconnectCable("USB-Kommunikation im Simulator ist aus.");
            } else if ("usb-output".equals(data.optString("type"))) {
                if (cableActive) cable.write(data.getString("data"));
            } else if ("sd-files".equals(data.optString("type"))) {
                chooseExport(data.getJSONArray("files"));
            } else if ("media-status".equals(data.optString("type"))) {
                status.setText(data.getString("message"));
            } else if ("apdu".equals(data.optString("type"))) {
                String request = data.getString("request");
                String hex = data.getString("hex");
                if (!request.matches("[a-f0-9-]{36}") || !hex.matches("(?i)([a-f0-9]{2}){4,4096}")) return;
                io.execute(() -> exchange(endpoint, request, hex.toLowerCase(java.util.Locale.ROOT)));
            }
        } catch (JSONException ignored) { }
    }

    private void showMedia() {
        String[] actions = {"PSBT von SD-Karte öffnen", "PSBT auf SD-Karte speichern",
                cableActive ? "Kabelverbindung trennen" : "Kabelverbindung herstellen"};
        new AlertDialog.Builder(this).setTitle("SD-Karte und Kabel")
                .setItems(actions, (dialog, choice) -> {
                    if (choice == 0) {
                        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        open.addCategory(Intent.CATEGORY_OPENABLE);
                        open.setType("*/*");
                        startActivityForResult(open, OPEN_PSBT);
                    } else if (choice == 1) {
                        post("sd-export", null, null);
                    } else if (cableActive) {
                        disconnectCable("Kabelverbindung getrennt.");
                    } else {
                        showCable();
                    }
                }).show();
    }

    private void chooseExport(JSONArray files) throws JSONException {
        if (files.length() == 0) {
            status.setText("Auf der Simulator-SD-Karte liegen keine PSBT-Dateien.");
            return;
        }
        String[] names = new String[files.length()];
        for (int i = 0; i < names.length; i++) names[i] = files.getJSONObject(i).getString("name");
        new AlertDialog.Builder(this).setTitle("PSBT speichern").setItems(names, (dialog, choice) -> {
            pendingExport = Base64.decode(files.optJSONObject(choice).optString("data"), Base64.DEFAULT);
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.addCategory(Intent.CATEGORY_OPENABLE);
            save.setType("application/octet-stream");
            save.putExtra(Intent.EXTRA_TITLE, names[choice]);
            startActivityForResult(save, SAVE_PSBT);
        }).show();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == OPEN_PSBT && resultCode == RESULT_OK && result != null) {
            io.execute(() -> importPsbt(result.getData()));
        } else if (requestCode == SAVE_PSBT) {
            byte[] data = pendingExport;
            pendingExport = null;
            if (data != null && resultCode == RESULT_OK && result != null) {
                io.execute(() -> {
                    try (OutputStream target = getContentResolver().openOutputStream(result.getData(), "wt")) {
                        if (target == null) throw new IOException();
                        target.write(data);
                        runOnUiThread(() -> status.setText("PSBT gespeichert."));
                    } catch (IOException | SecurityException error) {
                        runOnUiThread(() -> status.setText("PSBT konnte nicht gespeichert werden."));
                    }
                });
            }
        }
    }

    private void importPsbt(Uri uri) {
        try (Cursor metadata = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
             InputStream source = getContentResolver().openInputStream(uri)) {
            if (metadata == null || !metadata.moveToFirst() || source == null) throw new IOException();
            String name = metadata.getString(0);
            if (name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".psbt"))
                throw new IOException();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int bytes;
            while ((bytes = source.read(chunk)) != -1) {
                if (data.size() + bytes > MAX_FILE_SIZE) throw new IOException();
                data.write(chunk, 0, bytes);
            }
            if (data.size() == 0) throw new IOException();
            String encoded = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
            runOnUiThread(() -> post("sd-import", name, encoded));
        } catch (IOException | SecurityException error) {
            runOnUiThread(() -> status.setText("Wähle eine lesbare PSBT-Datei bis 1 MiB."));
        }
    }

    private void showCable() {
        if (!usbEnabled) {
            status.setText("In Specter A zuerst unter Device settings → Communication USB aktivieren.");
            return;
        }
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(36, 0, 36, 0);
        EditText address = new EditText(this);
        address.setHint("IPv4-Adresse des PCs");
        address.setSingleLine();
        address.setInputType(InputType.TYPE_CLASS_PHONE);
        EditText code = new EditText(this);
        code.setHint("Code vom PC");
        code.setSingleLine();
        fields.addView(address);
        fields.addView(code);
        new AlertDialog.Builder(this).setTitle("USB-Kabel verbinden")
            .setMessage("USB-Tethering am Handy aktivieren und Specter USB Bridge auf dem PC starten.")
            .setView(fields).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Verbinden", (dialog, selected) -> {
                String ip = address.getText().toString().trim();
                String pairing = code.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || !pairing.matches("[0-9a-f]{12}")) {
                    status.setText("IPv4-Adresse und USB-Code prüfen.");
                    return;
                }
                status.setText("Kabelverbindung wird aufgebaut …");
                cableActive = true;
                cable.open(ip, pairing, new CableConnection.Listener() {
                    public void attached() {
                        post("usb-connected", null, null);
                        status.setText("Kabel verbunden. Wallet am PC öffnen.");
                    }
                    public void received(String data) { post("usb-data", null, data); }
                    public void disconnected(String message) { disconnectCable(message); }
                });
            }).show();
    }

    private void disconnectCable(String message) {
        cable.close();
        cableActive = false;
        post("usb-disconnect", null, null);
        status.setText(message);
    }

    private void post(String type, String name, String data) {
        if (port == null) return;
        try {
            JSONObject message = new JSONObject().put("type", type);
            if (name != null) message.put("name", name);
            if (data != null) message.put("data", data);
            port.postMessage(new WebMessage(message.toString()));
        } catch (JSONException | IllegalStateException ignored) { }
    }

    private void onTag(Tag tag) {
        if (!enabled) return;
        IsoDep next = IsoDep.get(tag);
        if (next == null) {
            runOnUiThread(() -> status.setText("Diese Karte bietet kein ISO-DEP. Eine Specter Java Card vorhalten."));
            return;
        }
        io.execute(() -> {
            if (!enabled) return;
            closeCard();
            try {
                next.connect();
                next.setTimeout(4000);
                if (!enabled) { next.close(); return; }
                card = next;
                runOnUiThread(() -> {
                    if (enabled && card == next) {
                        status.setText("Java Card erkannt. Karte am Handy lassen.");
                        sendPresence(true);
                    }
                });
            } catch (IOException | SecurityException error) {
                try { next.close(); } catch (IOException ignored) { }
                lost();
            }
        });
    }

    private void exchange(WebMessagePort endpoint, String request, String hex) {
        String reply = "";
        IsoDep active = card;
        if (enabled && active != null) {
            boolean select = SELECT_MEMORY_CARD.equals(hex);
            if (select || (appletSelected && hex.startsWith("b0"))) {
                try {
                    byte[] response = active.transceive(decode(hex));
                    reply = encode(response);
                    if (select) appletSelected = reply.endsWith("9000");
                } catch (IOException | SecurityException error) {
                    closeCard();
                    lost();
                }
            }
        }
        String responseHex = reply;
        runOnUiThread(() -> {
            if (endpoint != port) return;
            try {
                endpoint.postMessage(new WebMessage(new JSONObject()
                        .put("type", "apdu").put("request", request).put("hex", responseHex).toString()));
            } catch (JSONException | IllegalStateException ignored) { }
        });
    }

    private void sendPresence(boolean present) {
        if (port == null) return;
        try {
            port.postMessage(new WebMessage(new JSONObject()
                    .put("type", "presence").put("present", present).toString()));
        } catch (JSONException | IllegalStateException ignored) { }
    }

    private void lost() {
        runOnUiThread(() -> {
            sendPresence(false);
            if (enabled) status.setText("Karte erneut ans Handy halten.");
        });
    }

    private void closeCard() {
        IsoDep previous = card;
        card = null;
        appletSelected = false;
        if (previous != null) {
            try { previous.close(); } catch (IOException ignored) { }
        }
    }

    private void stopReader() {
        if (!enabled) return;
        enabled = false;
        adapter.disableReaderMode(this);
        io.execute(this::closeCard);
        sendPresence(false);
        toggle.setText("NFC einschalten");
        if (connectedToPage) status.setText("NFC ist ausgeschaltet.");
    }

    @Override protected void onPause() {
        stopReader();
        super.onPause();
    }

    @Override protected void onDestroy() {
        cable.destroy();
        if (port != null) port.close();
        io.shutdown();
        web.destroy();
        super.onDestroy();
    }

    private static byte[] decode(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private static String encode(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value & 255) >>> 4, 16));
            result.append(Character.forDigit(value & 15, 16));
        }
        return result.toString();
    }
}

