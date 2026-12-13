
package com.clavastack.specternfc;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class CableConnection {
    interface Listener {
        void attached();
        void received(String base64);
        void disconnected(String message);
    }

    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Socket active;

    void open(String address, String code, Listener listener) {
        close();
        Socket socket = new Socket();
        active = socket;
        new Thread(() -> {
            String result = "USB connection closed.";
            try {
                socket.connect(new InetSocketAddress(address, 8790), 5000);
                socket.setSoTimeout(5000);
                socket.getOutputStream().write((code + "\n").getBytes(StandardCharsets.US_ASCII));
                InputStream input = socket.getInputStream();
                if (input.read() != 1) throw new IOException("Pairing failed");
                socket.setSoTimeout(0);
                main.post(() -> { if (active == socket) listener.attached(); });
                DataInputStream frames = new DataInputStream(input);
                while (true) {
                    int length = frames.readInt();
                    if (length < 0 || length > 16384) throw new IOException("Invalid USB payload");
                    byte[] data = new byte[length];
                    frames.readFully(data);
                    String encoded = Base64.encodeToString(data, Base64.NO_WRAP);
                    main.post(() -> { if (active == socket) listener.received(encoded); });
                }
            } catch (IOException error) {
                result = "USB connection ended. Check USB tethering, address, and pairing code.";
            } finally {
                terminate(socket);
                String message = result;
                main.post(() -> {
                    if (active != socket) return;
                    active = null;
                    listener.disconnected(message);
                });
            }
        }, "specter-usb-reader").start();
    }

    void write(String base64) {
        Socket socket = active;
        if (socket == null) return;
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
        writer.execute(() -> {
            try {
                DataOutputStream frames = new DataOutputStream(socket.getOutputStream());
                for (int offset = 0; offset < bytes.length; offset += 16384) {
                    int length = Math.min(16384, bytes.length - offset);
                    frames.writeInt(length);
                    frames.write(bytes, offset, length);
                }
            }
            catch (IOException error) { terminate(socket); }
        });
    }

    void close() {
        Socket socket = active;
        active = null;
        if (socket != null) terminate(socket);
    }

    void destroy() {
        close();
        writer.shutdownNow();
    }

    private static void terminate(Socket socket) {
        try { socket.close(); } catch (IOException ignored) { }
    }
}

