package me.rerere.ai.provider;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** Real HTTP/1.1 loopback; no mock call counts and no external endpoint. */
public class MemorySingleDispatchTest {
    private static final String BODY = "{\"model\":\"deepseek-chat\",\"messages\":[{\"role\":\"user\",\"content\":\"synthetic\"}]}";

    @Test public void completePost408IsNotResent() throws Exception { exercise(408, null); }
    @Test public void completePost503RetryAfterZeroIsNotResent() throws Exception { exercise(503, "0"); }
    @Test public void completePost307IsNotResent() throws Exception { exercise(307, null); }
    @Test public void completePost401IsNotResent() throws Exception { exercise(401, null); }

    private void exercise(int status, String retryAfter) throws Exception {
        AtomicInteger count = new AtomicInteger();
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        Loopback server = new Loopback(status, retryAfter, count, bodies);
        OkHttpClient ordinary = new OkHttpClient.Builder()
                .retryOnConnectionFailure(true).followRedirects(true)
                .authenticator((route, response) -> response.request().newBuilder()
                        .header("Authorization", "Bearer renewed-fixture").build())
                .build();
        server.start();
        try {
            Call.Factory paid = MemorySingleDispatch.create(ordinary);
            Request request = new Request.Builder().url("http://127.0.0.1:" + server.port() + "/v1/chat/completions")
                    .post(RequestBody.create(BODY, MediaType.get("application/json"))).build();
            Call first = paid.newCall(request);
            try (Response rejected = first.execute()) { assertEquals(status, rejected.code()); }
            assertEquals(1, count.get());
            assertEquals(Collections.singletonList("POST " + BODY), bodies);
            // An accidental clone of the already-dispatched call has the same fence.
            try (Response ignored = first.clone().execute()) { fail("A clone must not dispatch again"); }
            catch (IOException expected) { assertTrue(expected.getMessage().contains("cannot be replayed")); }
            assertEquals(1, count.get());
            // A separately authorized operation creates a fresh call/fence, not a clone.
            try (Response confirmed = paid.newCall(request).execute()) { assertEquals(200, confirmed.code()); }
            assertEquals(2, count.get());
            assertEquals("POST " + BODY, bodies.get(1));
        } finally { server.close(); ordinary.connectionPool().evictAll(); ordinary.dispatcher().executorService().shutdownNow(); }
    }

    @Test public void ordinaryGetStillFollowsExistingRetryPolicy() throws Exception {
        AtomicInteger count = new AtomicInteger();
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        Loopback server = new Loopback(503, "0", count, bodies);
        OkHttpClient ordinary = new OkHttpClient.Builder().retryOnConnectionFailure(true).build();
        server.start();
        try {
            MemorySingleDispatch.create(ordinary); // must not mutate the original client's behavior
            Request request = new Request.Builder().url("http://127.0.0.1:" + server.port() + "/models").get().build();
            try (Response result = ordinary.newCall(request).execute()) { assertEquals(200, result.code()); }
            assertEquals(2, count.get());
            assertEquals(java.util.Arrays.asList("GET ", "GET "), bodies);
        } finally { server.close(); ordinary.connectionPool().evictAll(); ordinary.dispatcher().executorService().shutdownNow(); }
    }
    // java.net is present on the Android javac bootclasspath; jdk.httpserver is not.
    // Record exchanges only after the socket has delivered the entire client body.
    private static final class Loopback implements AutoCloseable {
        final ServerSocket listener;
        final int firstStatus; final String retryAfter;
        final AtomicInteger count; final List<String> bodies;
        final Thread thread;
        volatile Throwable failure;

        Loopback(int firstStatus, String retryAfter, AtomicInteger count, List<String> bodies) throws IOException {
            this.firstStatus = firstStatus; this.retryAfter = retryAfter; this.count = count; this.bodies = bodies;
            listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(this::serve, "synthetic-memory-http");
            thread.setDaemon(true);
        }

        void start() { thread.start(); }
        int port() { return listener.getLocalPort(); }
        @Override public void close() throws Exception {
            listener.close(); thread.join(5000);
            if (thread.isAlive()) throw new AssertionError("loopback did not close");
            if (failure != null) throw new AssertionError("loopback failed", failure);
        }
        void serve() {
            try {
                while (!listener.isClosed()) {
                    try (Socket client = listener.accept()) {
                        client.setSoTimeout(4000);
                        InputStream input = new BufferedInputStream(client.getInputStream());
                        String request = line(input);
                        if (request == null || request.isEmpty()) continue;
                        String[] fields = request.split(" ", 3);
                        if (fields.length != 3) throw new IOException("invalid request line");
                        int length = 0;
                        for (String h; (h = line(input)) != null && !h.isEmpty();) {
                            int colon = h.indexOf(':');
                            if (colon > 0 && h.substring(0, colon).equalsIgnoreCase("Content-Length"))
                                length = Integer.parseInt(h.substring(colon + 1).trim());
                        }
                        if (length < 0 || length > 65536) throw new IOException("unexpected fixture size");
                        byte[] body = new byte[length];
                        int pos = 0;
                        while (pos < length) { int n = input.read(body, pos, length-pos); if (n < 0) throw new EOFException(); pos += n; }
                        bodies.add(fields[0] + " " + new String(body, StandardCharsets.UTF_8));
                        int status = count.incrementAndGet() == 1 ? firstStatus : 200;
                        String response = "HTTP/1.1 " + status + " fixture\r\nContent-Length: 0\r\nConnection: close\r\n"
                            + (status != 200 && retryAfter != null ? "Retry-After: " + retryAfter + "\r\n" : "")
                            + (status == 307 ? "Location: /v1/chat/completions\r\n" : "") + "\r\n";
                        client.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                        client.getOutputStream().flush();
                    }
                }
            } catch (Throwable t) { if (!listener.isClosed()) failure = t; }
        }
        static String line(InputStream input) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (int c; (c = input.read()) != -1;) {
                if (c == '\n') return bytes.toString("US-ASCII");
                if (c != '\r') bytes.write(c);
                if (bytes.size() > 8192) throw new IOException("unexpected header length");
            }
            return bytes.size() == 0 ? null : bytes.toString("US-ASCII");
        }
    }
}
