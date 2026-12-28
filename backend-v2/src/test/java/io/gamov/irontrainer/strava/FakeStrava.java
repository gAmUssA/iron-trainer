package io.gamov.irontrainer.strava;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** A Strava whose device-name answers a test can hold back, so it can act while the
 * lookups are running. WireMock only delays by time. */
public class FakeStrava implements QuarkusTestResourceLifecycleManager {

    static final String NO_DEVICE = "";
    static final String DROPPED = "dropped";
    static final String RATE_LIMITED = "429";

    private static final int ANSWER_LIMIT_S = 60;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Served to a sync, by its bearer token. */
    final Map<String, List<Map<String, Object>>> activities = new ConcurrentHashMap<>();
    /** Device name, or one of the constants above, by activity id. */
    final Map<Long, String> devices = new ConcurrentHashMap<>();
    /** Ids whose device name was asked for, in order. */
    final List<Long> lookups = new CopyOnWriteArrayList<>();
    /** Device-name answers wait for this. */
    volatile CountDownLatch gate = new CountDownLatch(0);

    private HttpServer server;

    @Override
    public Map<String, String> start() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("The fake Strava could not start", e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/api/v3/athlete/activities", x -> {
            String token = x.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
            boolean first = x.getRequestURI().getQuery().matches("(.*&)?page=1(&.*)?");
            send(x, 200, first ? activities.getOrDefault(token, List.of()) : List.of());
        });
        server.createContext("/api/v3/activities/", this::detail);
        server.start();
        return Map.of("quarkus.rest-client.strava.url",
                "http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":" + server.getAddress().getPort());
    }

    private void detail(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
        lookups.add(id);
        try {
            if (!gate.await(ANSWER_LIMIT_S, TimeUnit.SECONDS)) throw new IOException("the test never opened the gate");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String device = devices.getOrDefault(id, NO_DEVICE);
        if (device.equals(DROPPED)) {
            x.close();
        } else if (device.equals(RATE_LIMITED)) {
            send(x, 429, Map.of());
        } else {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("id", id);
            body.put("device_name", device.equals(NO_DEVICE) ? null : device);
            send(x, 200, body);
        }
    }

    private static void send(HttpExchange x, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }

    @Override
    public void inject(TestInjector injector) {
        injector.injectIntoFields(this, new TestInjector.MatchesType(FakeStrava.class));
    }

    @Override
    public void stop() {
        if (server != null) server.stop(0);
    }
}
