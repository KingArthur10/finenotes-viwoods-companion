package com.finenotes.viwoods;

import android.util.Log;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * FineNotes' line to the companion: HTTP on the loopback address only, so
 * nothing off the tablet can reach it. Protocol 1:
 *
 *   GET  /v1/hello   who is here: {"app","version","protocol","ready","engine"}
 *   POST /v1/state   {"regions":[[l,t,r,b],…], "color":"#rrggbb", "width":px, "ttl":ms}
 *                    where preview ink may start and be drawn, screen px;
 *                    no regions is off. Sent again before ttl runs out.
 *   POST /v1/clear   {"rects":[[l,t,r,b],…]} or {"all":true}: take the preview off
 *   POST /v1/off     stop, and take all the preview off
 *   GET  /v1/status  what it is doing, for diagnostics
 *
 * Bodies are JSON sent as text/plain, so a page's fetch needs no CORS
 * preflight; OPTIONS is answered anyway.
 */
final class ControlServer {
    static final int PORT = 47811;
    static final int PROTOCOL = 1;
    private static final int MAX_BODY = 64 * 1024;

    private final PreviewInk ink;
    private final String version;
    private volatile ServerSocket server;
    private Thread thread;

    ControlServer(PreviewInk ink, String version) {
        this.ink = ink;
        this.version = version;
    }

    void start() {
        thread = new Thread(this::serve, "fn-viwoods-server");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        try {
            ServerSocket s = server;
            if (s != null) s.close();
        } catch (IOException ignored) {
            // closing anyway
        }
    }

    private void serve() {
        try (ServerSocket s = new ServerSocket(PORT, 16, InetAddress.getByName("127.0.0.1"))) {
            server = s;
            Log.i(PreviewInk.TAG, "listening on 127.0.0.1:" + PORT);
            while (!s.isClosed()) {
                try (Socket sock = s.accept()) {
                    sock.setTcpNoDelay(true);
                    sock.setSoTimeout(2000);
                    handle(sock);
                } catch (IOException e) {
                    if (!s.isClosed()) Log.w(PreviewInk.TAG, "request: " + e);
                }
            }
        } catch (IOException e) {
            ink.error = "server: " + e;
            Log.e(PreviewInk.TAG, "server", e);
        }
    }

    private void handle(Socket sock) throws IOException {
        InputStream in = new BufferedInputStream(sock.getInputStream());
        String requestLine = readLine(in);
        if (requestLine == null) return;
        String[] parts = requestLine.split(" ");
        String method = parts.length > 0 ? parts[0] : "";
        String path = parts.length > 1 ? parts[1] : "";
        int length = 0;
        for (String h = readLine(in); h != null && !h.isEmpty(); h = readLine(in)) {
            int colon = h.indexOf(':');
            if (colon > 0 && h.substring(0, colon).trim().equalsIgnoreCase("content-length")) {
                try {
                    length = Integer.parseInt(h.substring(colon + 1).trim());
                } catch (NumberFormatException ignored) {
                    length = 0;
                }
            }
        }
        if (length < 0 || length > MAX_BODY) {
            reply(sock.getOutputStream(), 413, "{\"error\":\"too large\"}");
            return;
        }
        byte[] body = in.readNBytes(length);
        String text = new String(body, StandardCharsets.UTF_8);
        OutputStream out = sock.getOutputStream();
        if (method.equals("OPTIONS")) {
            reply(out, 204, "");
            return;
        }
        try {
            reply(out, 200, route(method, path, text));
        } catch (Exception e) {
            reply(out, 400, "{\"error\":" + Json.quote(String.valueOf(e)) + "}");
        }
    }

    private String route(String method, String path, String body) throws Exception {
        switch (path) {
            case "/v1/hello":
                return "{\"app\":\"finenotes-viwoods-companion\",\"version\":" + Json.quote(version)
                        + ",\"protocol\":" + PROTOCOL + ",\"ready\":" + ink.ready() + ",\"engine\":" + ink.engineVersion + "}";
            case "/v1/status":
                return ink.statusJson();
            case "/v1/state": {
                JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                ink.checkDevice();
                ink.setState(Json.rects(o.optJSONArray("regions")), Json.color(o.optString("color", "#000000")),
                        (float) o.optDouble("width", 3), o.optLong("ttl", 4000));
                return "{\"ok\":true}";
            }
            case "/v1/clear": {
                JSONObject o = new JSONObject(body.isEmpty() ? "{}" : body);
                if (o.optBoolean("all")) ink.clearAll();
                else ink.clear(Json.rects(o.optJSONArray("rects")));
                return "{\"ok\":true}";
            }
            case "/v1/off":
                ink.off();
                return "{\"ok\":true}";
            default:
                throw new IllegalArgumentException("unknown " + method + " " + path);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int c = in.read(); c != -1; c = in.read()) {
            if (c == '\n') return line.toString(StandardCharsets.UTF_8.name()).replace("\r", "");
            if (line.size() > 8192) throw new IOException("line too long");
            line.write(c);
        }
        return line.size() == 0 ? null : line.toString(StandardCharsets.UTF_8.name());
    }

    private static void reply(OutputStream out, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : status == 204 ? " No Content" : " Error") + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\n"
                + "Access-Control-Allow-Private-Network: true\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Length: " + b.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
