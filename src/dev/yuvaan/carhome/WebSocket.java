package dev.yuvaan.carhome;

import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// The little of RFC 6455 that a JSON conversation needs; Android has no
// WebSocket of its own.
final class WebSocket implements AutoCloseable {
    // The server ended it: its code and reason.
    static final class Closed extends IOException {
        final int code;

        Closed(int code, String reason) {
            super(reason);
            this.code = code;
        }
    }

    private static final int MOST = 16 << 20;
    private static final int TEXT = 1, CLOSE = 8, PING = 9, PONG = 10;

    private final SecureRandom random = new SecureRandom();
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;

    // header: one more request header, "Name: value", or null.
    WebSocket(String url, String header, int timeoutMs) throws IOException {
        URI u = URI.create(url);
        boolean tls = "wss".equals(u.getScheme());
        int port = u.getPort() > 0 ? u.getPort() : tls ? 443 : 80;
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(u.getHost(), port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            s.setTcpNoDelay(true);
            if (tls) {
                SSLSocket t = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, u.getHost(), port, true);
                s = t;
                // A plain SSLSocket checks the certificate but not whose it is.
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                t.setSSLParameters(p);
                t.startHandshake();
            }
            in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
            out = s.getOutputStream();
            byte[] nonce = new byte[16];
            random.nextBytes(nonce);
            String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
            out.write(("GET " + (u.getRawPath().isEmpty() ? "/" : u.getRawPath()) + " HTTP/1.1\r\nHost: " + u.getHost()
                    + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + key
                    + "\r\n" + (header == null ? "" : header + "\r\n") + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String status = line();
            boolean accepted = false;
            for (String l = line(); !l.isEmpty(); l = line()) {
                int colon = l.indexOf(':');
                if (colon > 0 && l.substring(0, colon).equalsIgnoreCase("Sec-WebSocket-Accept")) {
                    accepted = l.substring(colon + 1).trim().equals(accept(key));
                }
            }
            String[] parts = status.split(" ", 3);
            int code = parts.length > 1 && parts[1].matches("\\d{3}") ? Integer.parseInt(parts[1]) : 0;
            if (code != 101) throw new Closed(code, status);
            if (!accepted) throw new IOException("Not a WebSocket answer");
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
        socket = s;
    }

    private static String accept(String key) throws IOException {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(sha, Base64.NO_WRAP);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private String line() throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c = in.readUnsignedByte(); c != '\n'; c = in.readUnsignedByte()) {
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("Header too long");
        }
        return b.toString();
    }

    void timeout(int ms) throws IOException {
        socket.setSoTimeout(ms);
    }

    void send(JSONObject message) throws IOException {
        frame(TEXT, message.toString().getBytes(StandardCharsets.UTF_8));
    }

    private synchronized void frame(int kind, byte[] data) throws IOException {
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        ByteArrayOutputStream b = new ByteArrayOutputStream(data.length + 14);
        b.write(0x80 | kind);
        if (data.length < 126) {
            b.write(0x80 | data.length);
        } else if (data.length < 65536) {
            b.write(0x80 | 126);
            b.write(data.length >> 8);
            b.write(data.length);
        } else {
            b.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) b.write((int) ((long) data.length >> (8 * i)));
        }
        b.write(mask, 0, 4);
        for (int i = 0; i < data.length; i++) b.write(data[i] ^ mask[i & 3]);
        out.write(b.toByteArray());
        out.flush();
    }

    // The next whole message, text or binary: Gemini puts its JSON in both.
    JSONObject read() throws IOException {
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        while (true) {
            int first = in.readUnsignedByte(), second = in.readUnsignedByte(), kind = first & 15;
            long size = second & 127;
            if (size == 126) size = in.readUnsignedShort();
            else if (size == 127) size = in.readLong();
            if ((second & 0x80) != 0 || size < 0 || size + whole.size() > MOST) throw new IOException("Bad frame");
            byte[] data = new byte[(int) size];
            in.readFully(data);
            if (kind == PING) {
                frame(PONG, data);
            } else if (kind == CLOSE) {
                int code = data.length < 2 ? 1005 : (data[0] & 255) << 8 | data[1] & 255;
                throw new Closed(code, data.length < 3 ? "" : new String(data, 2, data.length - 2, StandardCharsets.UTF_8));
            } else if (kind != PONG) {
                whole.write(data, 0, data.length);
                if ((first & 0x80) == 0) continue;
                try {
                    return new JSONObject(new String(whole.toByteArray(), StandardCharsets.UTF_8));
                } catch (org.json.JSONException e) {
                    throw new IOException("Not JSON", e);
                }
            }
        }
    }

    @Override
    public void close() {
        try {
            socket.setSoTimeout(1000);
            frame(CLOSE, new byte[]{3, (byte) 232}); // 1000: done
        } catch (IOException ignored) {
        }
        cut();
    }

    // From any thread: also ends a read that is waiting.
    void cut() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
