package gr.hua.dit.streetfoodgo.ports;

import java.math.BigDecimal;

public record DeliveryEstimate(
        Long storeId,
        String address,
        BigDecimal deliveryFee,
        int etaMinutes
) {}