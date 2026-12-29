package me.rerere.ai.provider;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okio.BufferedSink;

/**
 * A memory attempt owns one reservation and durable dispatch fence. Do not let
 * the HTTP layer turn one such attempt into multiple billable exchanges.
 * The caller must create a NEW logical call after explicit recovery consent.
 * This factory is used only for opted-in inference POSTs, never shared GETs,
 * token refresh, quota queries or unprotected interactive chat.
 */
public final class MemorySingleDispatch {
    private MemorySingleDispatch() {}

    public static Call.Factory create(OkHttpClient original) {
        OkHttpClient isolated = original.newBuilder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                // Last network interceptor: even an application interceptor trying
                // chain.proceed twice cannot silently start a second HTTP exchange.
                .addNetworkInterceptor(chain -> {
                    Dispatch guard = chain.request().tag(Dispatch.class);
                    if (guard == null || !guard.sent.compareAndSet(false, true)) {
                        throw new IOException("Memory request cannot be replayed; review the previous dispatch");
                    }
                    return chain.proceed(chain.request());
                })
                .build();

        return request -> {
            RequestBody body = request.body();
            if (!"POST".equals(request.method()) || body == null || body.isDuplex()) {
                throw new IllegalArgumentException("Single-dispatch memory inference requires a non-duplex POST");
            }
            return isolated.newCall(request.newBuilder()
                    .post(new OneShotBody(body))
                    .tag(Dispatch.class, new Dispatch())
                    .build());
        };
    }

    private static final class Dispatch {
        final AtomicBoolean sent = new AtomicBoolean(false);
    }

    private static final class OneShotBody extends RequestBody {
        private final RequestBody original;
        OneShotBody(RequestBody original) { this.original = original; }
        @Override public MediaType contentType() { return original.contentType(); }
        @Override public long contentLength() throws IOException { return original.contentLength(); }
        @Override public boolean isOneShot() { return true; }
        // Logging may copy the body to a local buffer without dispatching it.
        // Network single-use is enforced by the separate Dispatch guard above.
        @Override public void writeTo(BufferedSink sink) throws IOException { original.writeTo(sink); }
    }
}
