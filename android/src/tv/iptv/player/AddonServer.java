package tv.iptv.player;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serves {@link Addon} to the player apps on this device. Two things keep the subscription private, because stream
 * links carry its username and password: the server listens on the loopback address only, so nothing else on the
 * network reaches it, and every path starts with a random secret that other apps on the device do not know.
 */
final class AddonServer {
    static final String VERSION = "2.1.0";
    static final int PORT = 7117;
    private static final int HEAD_MAX = 32768;

    private final ExecutorService pool = Executors.newFixedThreadPool(6);
    private volatile ServerSocket socket;
    private volatile boolean running;
    /** Whether players get an answer. Not when another app has the port. */
    static volatile boolean listening;

    /** Made once and kept, so the address that was added to a player stays valid. */
    static synchronized String secret() {
        String s = App.prefs.getString("addon_secret", "");
        if (s.length() == 32) return s;
        byte[] raw = new byte[16];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder();
        for (byte b : raw) sb.append(String.format("%02x", b));
        App.prefs.edit().putString("addon_secret", sb.toString()).commit();
        return sb.toString();
    }

    private static String authority() { return "127.0.0.1:" + PORT + "/" + secret(); }

    /** The link that makes Stremio-compatible players offer to install the addon. */
    static String installLink() { return "stremio://" + authority() + "/manifest.json"; }

    void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(() -> {
            try (ServerSocket s = new ServerSocket(PORT, 32, InetAddress.getByName("127.0.0.1"))) {
                socket = s;
                listening = running;
                Log.i(Xtream.TAG, "addon server on port " + PORT);
                while (running) {
                    final Socket client = s.accept();
                    pool.execute(() -> serve(client));
                }
            } catch (IOException e) {
                if (running) Log.w(Xtream.TAG, "addon server stopped: " + e.getMessage());
                running = false;
            }
        }, "addon-server");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        listening = false;
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        pool.shutdown();
    }

    private void serve(Socket client) {
        try (Socket s = client) {
            s.setSoTimeout(8000);
            String head = head(new BufferedInputStream(s.getInputStream()));
            if (head == null) return;
            String[] request = head.substring(0, Math.max(0, head.indexOf('\r'))).split(" ");
            if (request.length < 2) return;
            boolean body = !"HEAD".equals(request[0]);
            OutputStream out = s.getOutputStream();
            if ("OPTIONS".equals(request[0])) {
                respond(out, 204, "text/plain", new byte[0], false);
            } else if (body && !"GET".equals(request[0])) {
                respond(out, 405, "text/plain", new byte[0], false);
            } else {
                route(out, request[1], body);
            }
        } catch (Exception e) {
            // Never the path: it holds the secret.
            Log.w(Xtream.TAG, "addon request failed: " + e.getClass().getSimpleName());
        }
    }

    private static void route(OutputStream out, String target, boolean body) throws IOException {
        int q = target.indexOf('?');
        String[] path = (q < 0 ? target : target.substring(0, q)).split("/");
        if (path.length < 3 || !MessageDigest.isEqual(path[1].getBytes(StandardCharsets.UTF_8), secret().getBytes(StandardCharsets.UTF_8))) {
            respond(out, 404, "text/plain", new byte[0], body);
            return;
        }
        String[] parts = Arrays.copyOfRange(path, 2, path.length);
        if (parts.length == 1 && "logo.png".equals(parts[0])) {
            respond(out, 200, "image/png", logo(), body);
            return;
        }
        int last = parts.length - 1;
        JSONObject answer = null;
        int code = 404;
        if (parts[last].endsWith(".json")) {
            parts[last] = parts[last].substring(0, parts[last].length() - 5);
            try {
                answer = Addon.answer("http://" + authority(), parts);
                if (answer != null) code = 200;
            } catch (Exception e) {
                Log.w(Xtream.TAG, "addon " + parts[0] + " failed: " + e.getClass().getSimpleName());
                code = 502;
            }
        }
        respond(out, code, "application/json; charset=utf-8",
                (answer == null ? "{}" : answer.toString()).getBytes(StandardCharsets.UTF_8), body);
    }

    private static byte[] logo() throws IOException {
        try (InputStream in = App.ctx.getResources().openRawResource(R.drawable.ic_launcher)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** The request's head, or null when there is none. Players try https first: a TLS greeting is hung up on at once. */
    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream(1024);
        int tail = 0, cur;
        while ((cur = in.read()) != -1) {
            if (head.size() == 0 && (cur < 'A' || cur > 'Z')) return null;
            head.write(cur);
            tail = (tail << 8) | cur;
            if (tail == 0x0D0A0D0A) return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
            if (head.size() > HEAD_MAX) return null;
        }
        return null;
    }

    private static void respond(OutputStream out, int code, String type, byte[] bytes, boolean body) throws IOException {
        String reason = code == 200 ? "OK" : code == 204 ? "No Content" : code == 404 ? "Not Found" : code == 405 ? "Method Not Allowed" : "Bad Gateway";
        out.write(("HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + bytes.length
                + "\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nCache-Control: no-store"
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        if (body) out.write(bytes);
        out.flush();
    }
}
