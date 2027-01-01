package gr.hua.dit.streetfoodgo.controllers;

import gr.hua.dit.streetfoodgo.ports.DeliveryPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final DataSource dataSource;
    private final DeliveryPort deliveryPort;

    public HealthController(DataSource dataSource, DeliveryPort deliveryPort) {
        this.dataSource = dataSource;
        this.deliveryPort = deliveryPort;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp = isDatabaseUp();
        boolean deliveryUp = deliveryPort.isHealthy();

        String overallStatus;
        HttpStatus httpStatus;

        if (!dbUp) {
            overallStatus = "DOWN";
            httpStatus = HttpStatus.SERVICE_UNAVAILABLE;
        } else if (!deliveryUp) {
            overallStatus = "DEGRADED";
            httpStatus = HttpStatus.OK;
        } else {
            overallStatus = "UP";
            httpStatus = HttpStatus.OK;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", overallStatus);
        body.put("database", dbUp ? "UP" : "DOWN");
        body.put("externalDelivery", deliveryUp ? "UP" : "DOWN");
        body.put("timestamp", Instant.now().toString());

        return ResponseEntity.status(httpStatus).body(body);
    }

    private boolean isDatabaseUp() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (Exception ex) {
            return false;
        }
    }
}