package me.rerere.ai.provider;

import com.sun.net.httpserver.HttpServer;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.Test;
import java.io.IOException;
import java.net.InetSocketAddress;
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
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                byte[] bytes = exchange.getRequestBody().readAllBytes();
                bodies.add(exchange.getRequestMethod() + " " + new String(bytes, StandardCharsets.UTF_8));
                int n = count.incrementAndGet(); // recorded only after entire request body was read
                if (n == 1) {
                    if (retryAfter != null) exchange.getResponseHeaders().set("Retry-After", retryAfter);
                    if (status == 307) exchange.getResponseHeaders().set("Location", "/v1/chat/completions");
                }
                exchange.sendResponseHeaders(n == 1 ? status : 200, -1);
            } finally { exchange.close(); }
        });
        OkHttpClient ordinary = new OkHttpClient.Builder()
                .retryOnConnectionFailure(true).followRedirects(true)
                .authenticator((route, response) -> response.request().newBuilder()
                        .header("Authorization", "Bearer renewed-fixture").build())
                .build();
        server.start();
        try {
            Call.Factory paid = MemorySingleDispatch.create(ordinary);
            Request request = new Request.Builder().url("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions")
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
        } finally { server.stop(0); ordinary.connectionPool().evictAll(); ordinary.dispatcher().executorService().shutdownNow(); }
    }

    @Test public void ordinaryGetStillFollowsExistingRetryPolicy() throws Exception {
        AtomicInteger count = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/models", exchange -> {
            try {
                assertEquals("GET", exchange.getRequestMethod());
                int n = count.incrementAndGet();
                if (n == 1) exchange.getResponseHeaders().set("Retry-After", "0");
                exchange.sendResponseHeaders(n == 1 ? 503 : 200, -1);
            } finally { exchange.close(); }
        });
        OkHttpClient ordinary = new OkHttpClient.Builder().retryOnConnectionFailure(true).build();
        server.start();
        try {
            MemorySingleDispatch.create(ordinary); // must not mutate the original client's behavior
            Request request = new Request.Builder().url("http://127.0.0.1:" + server.getAddress().getPort() + "/models").get().build();
            try (Response result = ordinary.newCall(request).execute()) { assertEquals(200, result.code()); }
            assertEquals(2, count.get());
        } finally { server.stop(0); ordinary.connectionPool().evictAll(); ordinary.dispatcher().executorService().shutdownNow(); }
    }
}
