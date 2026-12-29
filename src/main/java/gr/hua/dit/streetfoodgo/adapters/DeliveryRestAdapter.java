package gr.hua.dit.streetfoodgo.adapters;

import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException.FailureType;
import gr.hua.dit.streetfoodgo.ports.DeliveryEstimate;
import gr.hua.dit.streetfoodgo.ports.DeliveryPort;
import gr.hua.dit.streetfoodgo.ports.DispatchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;

@Component
public class DeliveryRestAdapter implements DeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(DeliveryRestAdapter.class);

    private final RestClient restClient;
    private final String apiToken;
    private final int getMaxAttempts;
    private final long retryBackoffMs;

    public DeliveryRestAdapter(
            @Value("${external.delivery.base-url:http://localhost:9090}") String baseUrl,
            @Value("${external.delivery.api-token:dev-delivery-secret-token}") String apiToken,
            @Value("${external.delivery.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${external.delivery.read-timeout-ms:3000}") long readTimeoutMs,
            @Value("${external.delivery.get-max-attempts:2}") int getMaxAttempts,
            @Value("${external.delivery.retry-backoff-ms:250}") long retryBackoffMs) {

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();

        this.apiToken = apiToken;
        this.getMaxAttempts = Math.max(1, getMaxAttempts);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
    }

    @Override
    public DeliveryEstimate estimate(Long storeId, String address) {
        ExternalServiceException lastFailure = null;

        // Bounded retry (έως getMaxAttempts) ΜΟΝΟ για το ασφαλές/idempotent GET /estimate
        for (int attempt = 1; attempt <= getMaxAttempts; attempt++) {
            try {
                log.info("Calling external GET /api/v1/delivery/estimate (attempt {}/{}) storeId={}",
                        attempt, getMaxAttempts, storeId);

                DeliveryEstimate response = restClient.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/api/v1/delivery/estimate")
                                .queryParam("storeId", storeId)
                                .queryParam("address", address)
                                .build())
                        .retrieve()
                        .body(DeliveryEstimate.class);

                if (response == null || response.deliveryFee() == null) {
                    throw new ExternalServiceException(
                            "Μη έγκυρη απάντηση από την εξωτερική υπηρεσία εκτίμησης παράδοσης",
                            FailureType.INVALID_RESPONSE,
                            false);
                }

                return response;

            } catch (HttpClientErrorException ex) {
                // 4xx = επιχειρησιακή/εισόδου απόρριψη -> ΔΕΝ κάνουμε retry
                int status = ex.getStatusCode().value();
                if (status == 422) {
                    throw new BusinessRuleException(
                            "Η διεύθυνση παράδοσης βρίσκεται εκτός ορίων εξυπηρέτησης");
                }
                if (status == 400) {
                    throw new BusinessRuleException(
                            "Μη έγκυρη διεύθυνση παράδοσης για εκτίμηση κόστους");
                }
                throw new ExternalServiceException(
                        "Απόρριψη αιτήματος εκτίμησης από την εξωτερική υπηρεσία (HTTP " + status + ")",
                        FailureType.SERVER_ERROR,
                        false,
                        ex);

            } catch (HttpServerErrorException ex) {
                log.warn("External GET /estimate returned HTTP {} on attempt {}/{}",
                        ex.getStatusCode().value(), attempt, getMaxAttempts);
                lastFailure = new ExternalServiceException(
                        "Η εξωτερική υπηρεσία παράδοσης επέστρεψε προσωρινό σφάλμα (HTTP "
                                + ex.getStatusCode().value() + ")",
                        FailureType.SERVER_ERROR,
                        false,
                        ex);

            } catch (ResourceAccessException ex) {
                FailureType type = isTimeout(ex) ? FailureType.TIMEOUT : FailureType.UNAVAILABLE;
                log.warn("External GET /estimate network failure ({}) on attempt {}/{}",
                        type, attempt, getMaxAttempts);
                lastFailure = new ExternalServiceException(
                        type == FailureType.TIMEOUT
                                ? "Η εξωτερική υπηρεσία παράδοσης καθυστέρησε υπερβολικά (timeout)"
                                : "Η εξωτερική υπηρεσία παράδοσης δεν είναι διαθέσιμη αυτή τη στιγμή",
                        type,
                        false,
                        ex);
            }

            if (attempt < getMaxAttempts && retryBackoffMs > 0) {
                sleepQuietly(retryBackoffMs);
            }
        }

        throw lastFailure;
    }

    @Override
    public DispatchResult dispatch(Long orderId, String pickupAddress, String dropoffAddress) {
        // ΑΠΑΓΟΡΕΥΕΤΑΙ το αυτόματο retry στο POST /dispatch για αποφυγή διπλής ανάθεσης διανομέα
        log.info("Calling external POST /api/v1/delivery/dispatch (single attempt, no retry) orderId={}",
                orderId);

        DispatchPayload payload = new DispatchPayload(orderId, pickupAddress, dropoffAddress);

        try {
            DispatchResult response = restClient.post()
                    .uri("/api/v1/delivery/dispatch")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(DispatchResult.class);

            if (response == null || response.trackingId() == null || response.trackingId().isBlank()) {
                throw new ExternalServiceException(
                        "Μη έγκυρη απάντηση από την εξωτερική υπηρεσία διανομής",
                        FailureType.INVALID_RESPONSE,
                        true);
            }

            return response;

        } catch (HttpClientErrorException ex) {
            int status = ex.getStatusCode().value();
            if (status == 409) {
                throw new BusinessRuleException(
                        "Δεν υπάρχουν διαθέσιμοι διανομείς στην περιοχή αυτή τη στιγμή");
            }
            if (status == 400) {
                throw new BusinessRuleException(
                        "Μη έγκυρα στοιχεία αποστολής προς την υπηρεσία διανομής");
            }
            if (status == 401 || status == 403) {
                throw new ExternalServiceException(
                        "Αποτυχία πιστοποίησης με την εξωτερική υπηρεσία διανομής",
                        FailureType.AUTH_ERROR,
                        false,
                        ex);
            }
            throw new ExternalServiceException(
                    "Σφάλμα αιτήματος προς την εξωτερική υπηρεσία διανομής (HTTP " + status + ")",
                    FailureType.SERVER_ERROR,
                    false,
                    ex);

        } catch (HttpServerErrorException ex) {
            log.error("External POST /dispatch failed with HTTP {} for orderId={}",
                    ex.getStatusCode().value(), orderId);
            throw new ExternalServiceException(
                    "Η εξωτερική υπηρεσία διανομής επέστρεψε σφάλμα (HTTP "
                            + ex.getStatusCode().value() + "). Η ανάθεση απαιτεί επιβεβαίωση.",
                    FailureType.SERVER_ERROR,
                    true,
                    ex);

        } catch (ResourceAccessException ex) {
            boolean timeout = isTimeout(ex);
            boolean connectRefused = isConnectFailure(ex);
            FailureType type = timeout ? FailureType.TIMEOUT : FailureType.UNAVAILABLE;
            boolean uncertain = !connectRefused;

            log.error("External POST /dispatch communication error ({}, uncertain={}) for orderId={}",
                    type, uncertain, orderId);

            throw new ExternalServiceException(
                    timeout
                            ? "Η εξωτερική υπηρεσία διανομής δεν απάντησε εγκαίρως (timeout). "
                            + "Η παραγγελία τέθηκε σε αναμονή επιβεβαίωσης διανομέα."
                            : "Αδυναμία επικοινωνίας με την εξωτερική υπηρεσία διανομής.",
                    type,
                    uncertain,
                    ex);
        }
    }

    @Override
    public Optional<DispatchResult> findDispatchByOrderId(Long orderId) {
        ExternalServiceException lastFailure = null;

        // Ασφαλές read-only GET για reconciliation μετά από αβέβαιο timeout
        for (int attempt = 1; attempt <= getMaxAttempts; attempt++) {
            try {
                log.info("Calling external GET /api/v1/delivery/dispatch/order/{} (attempt {}/{})",
                        orderId, attempt, getMaxAttempts);

                DispatchResult response = restClient.get()
                        .uri("/api/v1/delivery/dispatch/order/{orderId}", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                        .retrieve()
                        .body(DispatchResult.class);

                if (response == null || response.trackingId() == null || response.trackingId().isBlank()) {
                    throw new ExternalServiceException(
                            "Μη έγκυρη απάντηση κατά τον έλεγχο ανάθεσης διανομέα",
                            FailureType.INVALID_RESPONSE,
                            true);
                }

                return Optional.of(response);

            } catch (HttpClientErrorException ex) {
                int status = ex.getStatusCode().value();
                if (status == 404) {
                    // Επιβεβαιωμένα ΔΕΝ έχει καταχωρηθεί ανάθεση στο εξωτερικό σύστημα
                    return Optional.empty();
                }
                if (status == 401 || status == 403) {
                    throw new ExternalServiceException(
                            "Αποτυχία πιστοποίησης κατά τον έλεγχο ανάθεσης διανομέα",
                            FailureType.AUTH_ERROR,
                            false,
                            ex);
                }
                throw new ExternalServiceException(
                        "Σφάλμα ελέγχου ανάθεσης διανομέα (HTTP " + status + ")",
                        FailureType.SERVER_ERROR,
                        true,
                        ex);

            } catch (HttpServerErrorException ex) {
                log.warn("External GET /dispatch/order/{} returned HTTP {} on attempt {}/{}",
                        orderId, ex.getStatusCode().value(), attempt, getMaxAttempts);
                lastFailure = new ExternalServiceException(
                        "Προσωρινό σφάλμα εξωτερικής υπηρεσίας κατά τον έλεγχο ανάθεσης (HTTP "
                                + ex.getStatusCode().value() + ")",
                        FailureType.SERVER_ERROR,
                        true,
                        ex);

            } catch (ResourceAccessException ex) {
                FailureType type = isTimeout(ex) ? FailureType.TIMEOUT : FailureType.UNAVAILABLE;
                log.warn("External GET /dispatch/order/{} network failure ({}) on attempt {}/{}",
                        orderId, type, attempt, getMaxAttempts);
                lastFailure = new ExternalServiceException(
                        "Αδυναμία επικοινωνίας για έλεγχο ανάθεσης διανομέα",
                        type,
                        true,
                        ex);
            }

            if (attempt < getMaxAttempts && retryBackoffMs > 0) {
                sleepQuietly(retryBackoffMs);
            }
        }

        throw lastFailure;
    }

    @Override
    public boolean isHealthy() {
        try {
            restClient.get()
                    .uri("/api/v1/delivery/health")
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception ex) {
            log.warn("External delivery service health check failed: {}", ex.getMessage());
            return false;
        }
    }

    private boolean isTimeout(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isConnectFailure(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof ConnectException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private record DispatchPayload(Long orderId, String pickupAddress, String dropoffAddress) {}
}