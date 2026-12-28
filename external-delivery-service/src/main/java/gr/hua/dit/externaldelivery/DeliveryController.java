package gr.hua.dit.externaldelivery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@RestController
@RequestMapping("/api/v1/delivery")
public class DeliveryController {

    private static final Logger log = LoggerFactory.getLogger(DeliveryController.class);

    private final String expectedToken;
    private final Map<Long, DispatchResponse> dispatchesByOrderId = new ConcurrentHashMap<>();

    // Fault-injection ρυθμίσεις για tests & live demo
    private final AtomicLong artificialDelayMs = new AtomicLong(0);
    private final AtomicInteger failEstimateCount = new AtomicInteger(0);
    private final AtomicInteger failDispatchCount = new AtomicInteger(0);
    private volatile boolean simulateSlowAfterCommit = false;

    public DeliveryController(@Value("${delivery.api.token}") String expectedToken) {
        this.expectedToken = expectedToken;
    }

    // 1. GET /api/v1/delivery/estimate?storeId={id}&address={customerAddress}
    @GetMapping("/estimate")
    public ResponseEntity<?> estimate(
            @RequestParam(required = false) Long storeId,
            @RequestParam(required = false) String address,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId) throws InterruptedException {

        log.info("[corrId={}] GET /estimate storeId={} address={}", correlationId, storeId, address);

        applyArtificialDelay();

        if (failEstimateCount.getAndUpdate(c -> Math.max(0, c - 1)) > 0) {
            log.warn("[corrId={}] Simulating 503 Service Unavailable on GET /estimate", correlationId);
            return ResponseEntity.status(503).body(Map.of(
                    "error", "SERVICE_UNAVAILABLE",
                    "message", "Προσωρινή αδυναμία υπολογισμού παράδοσης"
            ));
        }

        if (storeId == null || storeId <= 0 || address == null || address.isBlank()) {
            return ResponseEntity.status(400).body(Map.of(
                    "error", "BAD_REQUEST",
                    "message", "Απαιτούνται έγκυρο storeId και διεύθυνση παράδοσης"
            ));
        }

        String normalized = address.trim().toLowerCase();
        if (normalized.contains("out-of-zone") || normalized.contains("εκτός") || normalized.contains("εκτος")) {
            return ResponseEntity.status(422).body(Map.of(
                    "error", "OUT_OF_SERVICE_AREA",
                    "message", "Η διεύθυνση βρίσκεται εκτός ορίων εξυπηρέτησης"
            ));
        }

        int hash = Math.abs((storeId + ":" + normalized).hashCode());
        BigDecimal fee = BigDecimal.valueOf(1.50 + (hash % 5) * 0.50).setScale(2, RoundingMode.HALF_UP);
        int etaMinutes = 20 + (hash % 26);

        return ResponseEntity.ok(new EstimateResponse(storeId, address.trim(), fee, etaMinutes));
    }

    // 2. POST /api/v1/delivery/dispatch (προστατευμένο με Bearer Token)
    @PostMapping("/dispatch")
    public ResponseEntity<?> dispatch(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestBody(required = false) DispatchRequest request) throws InterruptedException {

        log.info("[corrId={}] POST /dispatch orderId={}", correlationId,
                request != null ? request.orderId() : null);

        if (!isAuthorized(authorization)) {
            return ResponseEntity.status(401).body(Map.of(
                    "error", "UNAUTHORIZED",
                    "message", "Μη έγκυρο ή απόν Bearer Token"
            ));
        }

        if (request == null || request.orderId() == null
                || request.pickupAddress() == null || request.pickupAddress().isBlank()
                || request.dropoffAddress() == null || request.dropoffAddress().isBlank()) {
            return ResponseEntity.status(400).body(Map.of(
                    "error", "BAD_REQUEST",
                    "message", "Απαιτούνται orderId, pickupAddress και dropoffAddress"
            ));
        }

        if (!simulateSlowAfterCommit) {
            applyArtificialDelay();
        }

        if (failDispatchCount.getAndUpdate(c -> Math.max(0, c - 1)) > 0) {
            log.warn("[corrId={}] Simulating 503 Service Unavailable on POST /dispatch", correlationId);
            return ResponseEntity.status(503).body(Map.of(
                    "error", "SERVICE_UNAVAILABLE",
                    "message", "Προσωρινό σφάλμα εξωτερικής υπηρεσίας διανομής"
            ));
        }

        String dropoffLower = request.dropoffAddress().toLowerCase();
        if (dropoffLower.contains("no-courier") || dropoffLower.contains("χωρίς διανομέα")) {
            return ResponseEntity.status(409).body(Map.of(
                    "error", "NO_COURIER_AVAILABLE",
                    "message", "Δεν υπάρχουν διαθέσιμοι διανομείς στην περιοχή αυτή τη στιγμή"
            ));
        }

        DispatchResponse response = dispatchesByOrderId.computeIfAbsent(
                request.orderId(),
                id -> new DispatchResponse(
                        "TRK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                        id,
                        "ASSIGNED",
                        Instant.now().toString()
                )
        );

        if (simulateSlowAfterCommit) {
            applyArtificialDelay();
        }

        return ResponseEntity.status(201).body(response);
    }

    // 3. Lookup ανάθεσης ανά orderId (για recovery/reconciliation)
    @GetMapping("/dispatch/order/{orderId}")
    public ResponseEntity<?> getDispatchByOrder(
            @PathVariable Long orderId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {

        if (!isAuthorized(authorization)) {
            return ResponseEntity.status(401).body(Map.of("error", "UNAUTHORIZED"));
        }

        DispatchResponse existing = dispatchesByOrderId.get(orderId);
        if (existing == null) {
            return ResponseEntity.status(404).body(Map.of("error", "NOT_FOUND"));
        }
        return ResponseEntity.ok(existing);
    }

    // 4. Health & Admin Fault-Injection endpoints
    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "UP",
                "service", "external-delivery-service",
                "delayMs", artificialDelayMs.get()
        );
    }

    @PostMapping("/admin/fault")
    public Map<String, Object> configureFault(@RequestBody FaultConfig config) {
        if (config.delayMs() != null) {
            artificialDelayMs.set(Math.max(0, config.delayMs()));
        }
        if (config.failEstimateCount() != null) {
            failEstimateCount.set(Math.max(0, config.failEstimateCount()));
        }
        if (config.failDispatchCount() != null) {
            failDispatchCount.set(Math.max(0, config.failDispatchCount()));
        }
        if (config.slowAfterCommit() != null) {
            simulateSlowAfterCommit = config.slowAfterCommit();
        }
        return Map.of(
                "delayMs", artificialDelayMs.get(),
                "failEstimateCount", failEstimateCount.get(),
                "failDispatchCount", failDispatchCount.get(),
                "slowAfterCommit", simulateSlowAfterCommit
        );
    }

    @PostMapping("/admin/reset")
    public Map<String, Object> reset() {
        artificialDelayMs.set(0);
        failEstimateCount.set(0);
        failDispatchCount.set(0);
        simulateSlowAfterCommit = false;
        dispatchesByOrderId.clear();
        return Map.of("status", "RESET_OK");
    }

    private boolean isAuthorized(String authorization) {
        return authorization != null && authorization.equals("Bearer " + expectedToken);
    }

    private void applyArtificialDelay() throws InterruptedException {
        long delay = artificialDelayMs.get();
        if (delay > 0) {
            Thread.sleep(delay);
        }
    }

    public record EstimateResponse(Long storeId, String address, BigDecimal deliveryFee, int etaMinutes) {}
    public record DispatchRequest(Long orderId, String pickupAddress, String dropoffAddress) {}
    public record DispatchResponse(String trackingId, Long orderId, String status, String assignedAt) {}
    public record FaultConfig(Long delayMs, Integer failEstimateCount, Integer failDispatchCount, Boolean slowAfterCommit) {}
}