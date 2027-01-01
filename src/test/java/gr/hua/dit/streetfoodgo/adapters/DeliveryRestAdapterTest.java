package gr.hua.dit.streetfoodgo.adapters;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException.FailureType;
import gr.hua.dit.streetfoodgo.ports.DeliveryEstimate;
import gr.hua.dit.streetfoodgo.ports.DispatchResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryRestAdapterTest {

    private HttpServer mockServer;
    private DeliveryRestAdapter adapter;

    @BeforeEach
    void setUp() throws IOException {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool());
        mockServer.start();

        String baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();
        adapter = new DeliveryRestAdapter(
                baseUrl,
                "test-secret-token",
                500,
                400,
                2,
                50
        );
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    @DisplayName("B8β: Το GET /estimate κάνει bounded retry (2 προσπάθειες) σε προσωρινό 503 και πετυχαίνει στη 2η")
    void estimate_Transient503_RetriesOnceAndSucceeds() {
        AtomicInteger attempts = new AtomicInteger(0);

        mockServer.createContext("/api/v1/delivery/estimate", exchange -> {
            int current = attempts.incrementAndGet();
            if (current == 1) {
                sendJson(exchange, 503, "{\"error\":\"SERVICE_UNAVAILABLE\"}");
            } else {
                sendJson(exchange, 200,
                        "{\"storeId\":1,\"address\":\"Kallithea\",\"deliveryFee\":2.50,\"etaMinutes\":25}");
            }
        });

        DeliveryEstimate estimate = adapter.estimate(1L, "Kallithea");

        assertEquals(2, attempts.get());
        assertEquals(0, new BigDecimal("2.50").compareTo(estimate.deliveryFee()));
        assertEquals(25, estimate.etaMinutes());
    }

    @Test
    @DisplayName("B8γ: Το GET /estimate σε 422 (εκτός ζώνης) ρίχνει BusinessRuleException χωρίς retry")
    void estimate_OutOfZone422_ThrowsBusinessRuleWithoutRetry() {
        AtomicInteger attempts = new AtomicInteger(0);

        mockServer.createContext("/api/v1/delivery/estimate", exchange -> {
            attempts.incrementAndGet();
            sendJson(exchange, 422, "{\"error\":\"OUT_OF_SERVICE_AREA\"}");
        });

        assertThrows(BusinessRuleException.class,
                () -> adapter.estimate(1L, "out-of-zone"));

        assertEquals(1, attempts.get());
    }

    @Test
    @DisplayName("B8α: Το GET /estimate σε καθυστερημένη απάντηση κόβεται με TIMEOUT μετά από max 2 προσπάθειες")
    void estimate_SlowResponse_TriggersReadTimeoutAfterBoundedRetries() {
        AtomicInteger attempts = new AtomicInteger(0);

        mockServer.createContext("/api/v1/delivery/estimate", exchange -> {
            attempts.incrementAndGet();
            sleepQuietly(800);
            sendJson(exchange, 200,
                    "{\"storeId\":1,\"address\":\"Kallithea\",\"deliveryFee\":2.50,\"etaMinutes\":25}");
        });

        ExternalServiceException ex = assertThrows(ExternalServiceException.class,
                () -> adapter.estimate(1L, "Kallithea"));

        assertEquals(2, attempts.get());
        assertEquals(FailureType.TIMEOUT, ex.getFailureType());
        assertFalse(ex.isUncertainOutcome());
    }

    @Test
    @DisplayName("B7β & B7γ: Το POST /dispatch στέλνει Bearer Token και επιστρέφει trackingId (201)")
    void dispatch_ValidRequest_SendsBearerTokenAndReturnsTrackingId() {
        AtomicReference<String> receivedAuthHeader = new AtomicReference<>();

        mockServer.createContext("/api/v1/delivery/dispatch", exchange -> {
            receivedAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            sendJson(exchange, 201,
                    "{\"trackingId\":\"TRK-ABCD1234\",\"orderId\":42,\"status\":\"ASSIGNED\",\"assignedAt\":\"2026-12-27T20:00:00Z\"}");
        });

        DispatchResult result = adapter.dispatch(42L, "Βενιζέλου 10", "Συγγρού 120");

        assertEquals("Bearer test-secret-token", receivedAuthHeader.get());
        assertEquals("TRK-ABCD1234", result.trackingId());
        assertEquals("ASSIGNED", result.status());
    }

    @Test
    @DisplayName("B8α & B8β: Το POST /dispatch σε timeout ΔΕΝ κάνει retry (1 κλήση) και δηλώνει αβέβαιο αποτέλεσμα")
    void dispatch_SlowResponse_TriggersTimeoutWithoutRetryAndMarksUncertain() {
        AtomicInteger attempts = new AtomicInteger(0);

        mockServer.createContext("/api/v1/delivery/dispatch", exchange -> {
            attempts.incrementAndGet();
            sleepQuietly(800);
            sendJson(exchange, 201,
                    "{\"trackingId\":\"TRK-LATE\",\"orderId\":42,\"status\":\"ASSIGNED\",\"assignedAt\":\"2026-12-27T20:00:00Z\"}");
        });

        ExternalServiceException ex = assertThrows(ExternalServiceException.class,
                () -> adapter.dispatch(42L, "Βενιζέλου 10", "Συγγρού 120"));

        assertEquals(1, attempts.get());
        assertEquals(FailureType.TIMEOUT, ex.getFailureType());
        assertTrue(ex.isUncertainOutcome());
    }

    @Test
    @DisplayName("B8β & B8γ: Το POST /dispatch σε 503 ΔΕΝ κάνει retry και δηλώνει αβέβαιο αποτέλεσμα")
    void dispatch_Remote503_DoesNotRetryAndMarksUncertain() {
        AtomicInteger attempts = new AtomicInteger(0);

        mockServer.createContext("/api/v1/delivery/dispatch", exchange -> {
            attempts.incrementAndGet();
            sendJson(exchange, 503, "{\"error\":\"SERVICE_UNAVAILABLE\"}");
        });

        ExternalServiceException ex = assertThrows(ExternalServiceException.class,
                () -> adapter.dispatch(42L, "Βενιζέλου 10", "Συγγρού 120"));

        assertEquals(1, attempts.get());
        assertEquals(FailureType.SERVER_ERROR, ex.getFailureType());
        assertTrue(ex.isUncertainOutcome());
    }

    @Test
    @DisplayName("B8γ: Το POST /dispatch διαχωρίζει 409 (BusinessRuleException) και 401 (AUTH_ERROR)")
    void dispatch_Distinguishes409BusinessRejectAnd401AuthError() {
        mockServer.createContext("/api/v1/delivery/dispatch", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer test-secret-token".equals(auth)) {
                sendJson(exchange, 401, "{\"error\":\"UNAUTHORIZED\"}");
            } else {
                sendJson(exchange, 409, "{\"error\":\"NO_COURIER_AVAILABLE\"}");
            }
        });

        assertThrows(BusinessRuleException.class,
                () -> adapter.dispatch(42L, "Βενιζέλου 10", "no-courier"));

        String baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();
        DeliveryRestAdapter badTokenAdapter = new DeliveryRestAdapter(
                baseUrl, "wrong-token", 500, 400, 2, 50);

        ExternalServiceException authEx = assertThrows(ExternalServiceException.class,
                () -> badTokenAdapter.dispatch(42L, "Βενιζέλου 10", "Συγγρού 120"));

        assertEquals(FailureType.AUTH_ERROR, authEx.getFailureType());
        assertFalse(authEx.isUncertainOutcome());
    }

    @Test
    @DisplayName("Reconciliation: Το GET /dispatch/order/{id} επιστρέφει trackingId σε 200 και Optional.empty σε 404")
    void findDispatchByOrderId_ReturnsResultOn200_AndEmptyOn404() {
        AtomicReference<String> receivedAuthHeader = new AtomicReference<>();

        mockServer.createContext("/api/v1/delivery/dispatch/order/", exchange -> {
            receivedAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/42")) {
                sendJson(exchange, 200,
                        "{\"trackingId\":\"TRK-FOUND123\",\"orderId\":42,\"status\":\"ASSIGNED\",\"assignedAt\":\"2026-12-29T10:00:00Z\"}");
            } else {
                sendJson(exchange, 404, "{\"error\":\"NOT_FOUND\"}");
            }
        });

        Optional<DispatchResult> found = adapter.findDispatchByOrderId(42L);
        assertTrue(found.isPresent());
        assertEquals("TRK-FOUND123", found.get().trackingId());
        assertEquals("Bearer test-secret-token", receivedAuthHeader.get());

        Optional<DispatchResult> missing = adapter.findDispatchByOrderId(99L);
        assertTrue(missing.isEmpty());
    }

    @Test
    @DisplayName("Health Check: Επιστρέφει true σε 200 και false σε 503")
    void isHealthy_ReturnsTrueOn200_AndFalseOn503() {
        AtomicBoolean healthy = new AtomicBoolean(true);

        mockServer.createContext("/api/v1/delivery/health", exchange -> {
            if (healthy.get()) {
                sendJson(exchange, 200, "{\"status\":\"UP\"}");
            } else {
                sendJson(exchange, 503, "{\"status\":\"DOWN\"}");
            }
        });

        assertTrue(adapter.isHealthy());

        healthy.set(false);
        assertFalse(adapter.isHealthy());
    }

    private void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}