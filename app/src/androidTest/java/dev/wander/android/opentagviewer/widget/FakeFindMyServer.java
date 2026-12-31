package dev.wander.android.opentagviewer.widget;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Apple's report service on 127.0.0.1, which counts what arrives and answers as told. */
final class FakeFindMyServer implements AutoCloseable {
    static final String REPORTS = "/reports";
    static final String SIGN_IN = "/signin";

    /** Key id to what is held for it, as {@code find_my_report_double.py} makes it. */
    private final Map<String, String> held = new ConcurrentHashMap<>();
    private final ServerSocket socket;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    /** Said whatever was asked, or null to answer about the keys asked for. */
    @Nullable
    private volatile String body;

    FakeFindMyServer() throws IOException {
        this.socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        new Thread(this::serve, "fake-find-my").start();
    }

    FakeFindMyServer answering(final int withStatus, final String withBody) {
        this.status = withStatus;
        this.body = withBody;
        return this;
    }

    void holds(final String keyId, final String locationPayload) {
        this.held.put(keyId, locationPayload);
    }

    /** As Apple does: about the keys asked for and no others. For none of them, an empty list. */
    private String aboutTheKeysIn(final String asked) {
        final StringJoiner found = new StringJoiner(",");
        this.held.forEach((keyId, payload) -> {
            if (asked.contains(keyId)) {
                found.add(payload);
            }
        });
        return "{\"acsnLocations\": {\"statusCode\": \"200\", \"locationPayload\": ["
                + found + "]}}";
    }

    String address(final String path) {
        return "http://127.0.0.1:" + this.socket.getLocalPort() + path;
    }

    int reportRequests() {
        return (int) this.paths.stream().filter(REPORTS::equals).count();
    }

    int everythingElse() {
        return this.paths.size() - this.reportRequests();
    }

    private void serve() {
        while (!this.socket.isClosed()) {
            try (Socket caller = this.socket.accept()) {
                caller.setSoTimeout(5_000);
                this.answer(caller);
            } catch (final IOException closedOrGone) {
                // The next one, or the end.
            }
        }
    }

    private void answer(final Socket caller) throws IOException {
        final InputStream in = new BufferedInputStream(caller.getInputStream());
        final String request = line(in);
        int length = 0;
        for (String header = line(in); !header.isEmpty(); header = line(in)) {
            if (header.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                length = Integer.parseInt(header.substring(15).trim());
            }
        }
        final byte[] asked = new byte[length];
        for (int read = 0, now = 0; read < length && now != -1; read += Math.max(0, now)) {
            now = in.read(asked, read, length - read);
        }
        this.paths.add(request.split(" ")[1]);

        final String said = this.body;
        final byte[] answer = (said != null ? said
                : this.aboutTheKeysIn(new String(asked, StandardCharsets.UTF_8)))
                .getBytes(StandardCharsets.UTF_8);
        final OutputStream out = caller.getOutputStream();
        out.write(("HTTP/1.1 " + this.status + " Because\r\nContent-Length: " + answer.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(answer);
        out.flush();
    }

    private static String line(final InputStream in) throws IOException {
        final StringBuilder line = new StringBuilder();
        for (int c = in.read(); c != -1 && c != '\n'; c = in.read()) {
            if (c != '\r') {
                line.append((char) c);
            }
        }
        return line.toString();
    }

    @Override
    public void close() throws IOException {
        this.socket.close();
    }
}
