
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
import android.content.SharedPreferences;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
    private static final String DEFAULT_FIRMWARE_SOURCE =
            "https://github.com/sandman21vs/specter-diy/tree/esp32-p4-port";
    private static final String PREFERENCES = "specter_simulator_settings";
    private static final String KEY_FIRMWARE_SOURCE = "firmware_github_url";
    private static final String SELECT_MEMORY_CARD = "00a4040006b00b5111cb01";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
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
    private Button firmwareSettings;
    private SharedPreferences preferences;
    private boolean simulatorReady;
    private boolean initialFirmwareBuildApplied;
    private boolean firmwareBuildInProgress;
    private String lastFirmwareBuildStatus = "";
    private boolean usbEnabled;
    private boolean cableActive;
    private byte[] pendingExport;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        adapter = NfcAdapter.getDefaultAdapter(this);
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(12, 26, 39));
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setPadding(12, 4, 12, 0);
        toggle = new Button(this);
        toggle.setText("Enable NFC");
        toggle.setEnabled(false);
        toggle.setOnClickListener(v -> {
            if (enabled) {
                stopReader();
            } else if (adapter == null) {
                status.setText("This phone does not have an NFC reader.");
            } else if (!adapter.isEnabled()) {
                startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
            } else {
                enabled = true;
                toggle.setText("Disable NFC");
                status.setText("Hold the Specter Java Card against the phone.");
                adapter.enableReaderMode(this, this::onTag,
                        NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B |
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
            }
        });
        status = new TextView(this);
        status.setText("Loading simulator…");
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
        media.setText("SD & USB");
        media.setEnabled(false);
        media.setOnClickListener(v -> showMedia());
        firmwareSettings = new Button(this);
        firmwareSettings.setText("Settings");
        firmwareSettings.setTextSize(12);
        firmwareSettings.setEnabled(false);
        firmwareSettings.setOnClickListener(v -> showFirmwareSettings());
        toolbar.addView(toggle, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(media, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(firmwareSettings, new LinearLayout.LayoutParams(0, -2, 1));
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
                else status.setText("Preview unavailable. Check Tailscale and reopen the app.");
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
                firmwareSettings.setEnabled(true);
                status.setText("Starting Specter A…");
            } else if ("simulator-ready".equals(data.optString("type"))) {
                simulatorReady = data.optBoolean("ready");
                media.setEnabled(simulatorReady);
                if (simulatorReady) {
                    if (firmwareBuildInProgress) {
                        firmwareBuildInProgress = false;
                        status.setText("Firmware loaded on Specter A.");
                    } else if (!enabled && !cableActive) {
                        status.setText("Specter A is ready.");
                    }
                    applySavedFirmwareOnLaunch();
                }
            } else if ("usb-ready".equals(data.optString("type"))) {
                usbEnabled = data.optBoolean("enabled");
                if (!usbEnabled && cableActive) disconnectCable("USB communication is disabled in the simulator.");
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
        String[] actions = {"Open PSBT from SD card", "Save PSBT to SD card",
                cableActive ? "Disconnect USB cable" : "Connect USB cable"};
        new AlertDialog.Builder(this).setTitle("SD card & USB")
                .setItems(actions, (dialog, choice) -> {
                    if (choice == 0) {
                        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        open.addCategory(Intent.CATEGORY_OPENABLE);
                        open.setType("*/*");
                        startActivityForResult(open, OPEN_PSBT);
                    } else if (choice == 1) {
                        post("sd-export", null, null);
                    } else if (cableActive) {
                        disconnectCable("USB connection closed.");
                    } else {
                        showCable();
                    }
                }).show();
    }

    private void showFirmwareSettings() {
        EditText source = new EditText(this);
        source.setSingleLine();
        source.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        source.setHint(DEFAULT_FIRMWARE_SOURCE);
        source.setText(preferences.getString(KEY_FIRMWARE_SOURCE, ""));
        source.setSelection(source.length());
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(36, 0, 36, 0);
        fields.addView(source);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Firmware settings")
                .setMessage("Paste a GitHub repository, branch, pull request, or commit URL. " +
                        "The same build service as the web simulator builds the firmware. " +
                        "ESP32-P4 builds automatically use the Specter 2 case.")
                .setView(fields)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Use ESP32-P4 default", null)
                .setPositiveButton("Save and build", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String url = source.getText().toString().trim();
                if (url.isEmpty()) url = DEFAULT_FIRMWARE_SOURCE;
                if (!isGitHubSourceUrl(url)) {
                    source.setError("Enter an https://github.com/ repository, branch, PR, or commit link.");
                    return;
                }
                preferences.edit().putString(KEY_FIRMWARE_SOURCE, url).apply();
                initialFirmwareBuildApplied = true;
                dialog.dismiss();
                requestFirmwareBuild(url);
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
                preferences.edit().remove(KEY_FIRMWARE_SOURCE).apply();
                initialFirmwareBuildApplied = true;
                dialog.dismiss();
                requestFirmwareBuild(DEFAULT_FIRMWARE_SOURCE);
            });
        });
        dialog.show();
    }

    private boolean isGitHubSourceUrl(String value) {
        if (value.length() > 500) return false;
        Uri uri = Uri.parse(value);
        return "https".equals(uri.getScheme()) && "github.com".equalsIgnoreCase(uri.getHost()) &&
                uri.getUserInfo() == null && uri.getPort() == -1 && uri.getQuery() == null &&
                uri.getFragment() == null && uri.getPathSegments().size() >= 2;
    }

    private void applySavedFirmwareOnLaunch() {
        if (initialFirmwareBuildApplied || !connectedToPage) return;
        initialFirmwareBuildApplied = true;
        String saved = preferences.getString(KEY_FIRMWARE_SOURCE, "");
        if (saved != null && !saved.isEmpty()) {
            uiHandler.postDelayed(() -> requestFirmwareBuild(saved), 500);
        }
    }

    private void requestFirmwareBuild(String url) {
        if (!connectedToPage || web == null) {
            status.setText("Wait for the simulator to finish loading, then try again.");
            return;
        }
        if (firmwareBuildInProgress) {
            status.setText("A firmware build is already in progress.");
            return;
        }
        String quotedUrl = JSONObject.quote(url);
        String script = "(function(){const input=document.querySelector('[data-device=\\\"diy\\\"] [data-ab-input]');" +
                "const button=document.querySelector('[data-device=\\\"diy\\\"] [data-ab-load]');" +
                "if(!input||!button)return 'unavailable';if(button.disabled)return 'busy';" +
                "input.value=" + quotedUrl + ";input.dispatchEvent(new Event('input',{bubbles:true}));" +
                "button.click();return 'started';})()";
        web.evaluateJavascript(script, result -> {
            if ("\"started\"".equals(result)) {
                firmwareBuildInProgress = true;
                lastFirmwareBuildStatus = "";
                status.setText("Building firmware from GitHub… Keep the app open.");
                pollFirmwareBuildStatus(0);
            } else if ("\"busy\"".equals(result)) {
                status.setText("The simulator is already building firmware.");
            } else {
                status.setText("Firmware build controls are unavailable. Reload the simulator and try again.");
            }
        });
    }

    private void pollFirmwareBuildStatus(int attempt) {
        if (!firmwareBuildInProgress || isFinishing()) return;
        web.evaluateJavascript("(function(){const e=document.querySelector('[data-device=\\\"diy\\\"] .device-status');" +
                "return e?e.textContent:'';})()", result -> {
            String message;
            try {
                Object decoded = new org.json.JSONTokener(result).nextValue();
                message = decoded instanceof String ? (String) decoded : "";
            } catch (JSONException ignored) {
                message = "";
            }
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("build error") || lower.contains("build failed")) {
                firmwareBuildInProgress = false;
                status.setText(message);
                return;
            }
            if (!message.isEmpty() && !message.equals(lastFirmwareBuildStatus) &&
                    (lower.contains("build") || lower.contains("github") || lower.contains("starting"))) {
                lastFirmwareBuildStatus = message;
                status.setText(message);
            }
            if (firmwareBuildInProgress && attempt < 1200) {
                uiHandler.postDelayed(() -> pollFirmwareBuildStatus(attempt + 1), 1000);
            } else if (firmwareBuildInProgress) {
                firmwareBuildInProgress = false;
                status.setText("Build status timed out. Check the simulator page for details.");
            }
        });
    }

    private void chooseExport(JSONArray files) throws JSONException {
        if (files.length() == 0) {
            status.setText("There are no PSBT files on the simulator SD card.");
            return;
        }
        String[] names = new String[files.length()];
        for (int i = 0; i < names.length; i++) names[i] = files.getJSONObject(i).getString("name");
        new AlertDialog.Builder(this).setTitle("Save PSBT").setItems(names, (dialog, choice) -> {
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
                        runOnUiThread(() -> status.setText("PSBT saved."));
                    } catch (IOException | SecurityException error) {
                        runOnUiThread(() -> status.setText("Could not save PSBT."));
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
            runOnUiThread(() -> status.setText("Choose a readable PSBT file up to 1 MiB."));
        }
    }

    private void showCable() {
        if (!usbEnabled) {
            status.setText("First enable Device settings → Communication → USB in Specter A.");
            return;
        }
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(36, 0, 36, 0);
        EditText address = new EditText(this);
        address.setHint("PC IPv4 address");
        address.setSingleLine();
        address.setInputType(InputType.TYPE_CLASS_PHONE);
        EditText code = new EditText(this);
        code.setHint("Pairing code from PC");
        code.setSingleLine();
        fields.addView(address);
        fields.addView(code);
        new AlertDialog.Builder(this).setTitle("Connect USB cable")
            .setMessage("Enable USB tethering on the phone and start Specter USB Bridge on the PC.")
            .setView(fields).setNegativeButton("Cancel", null)
            .setPositiveButton("Connect", (dialog, selected) -> {
                String ip = address.getText().toString().trim();
                String pairing = code.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || !pairing.matches("[0-9a-f]{12}")) {
                    status.setText("Check the IPv4 address and pairing code.");
                    return;
                }
                status.setText("Connecting over USB…");
                cableActive = true;
                cable.open(ip, pairing, new CableConnection.Listener() {
                    public void attached() {
                        post("usb-connected", null, null);
                        status.setText("USB connected. Open the wallet on the PC.");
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
            runOnUiThread(() -> status.setText("This card does not support ISO-DEP. Present a Specter Java Card."));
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
                        status.setText("Java Card detected. Keep the card against the phone.");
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
            if (enabled) status.setText("Hold the card against the phone again.");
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
        toggle.setText("Enable NFC");
        if (connectedToPage) status.setText("NFC is disabled.");
    }

    @Override protected void onPause() {
        stopReader();
        super.onPause();
    }

    @Override protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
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

