package gr.hua.dit.streetfoodgo.ports;

import java.util.Optional;

public interface DeliveryPort {

    DeliveryEstimate estimate(Long storeId, String address);

    DispatchResult dispatch(Long orderId, String pickupAddress, String dropoffAddress);

    Optional<DispatchResult> findDispatchByOrderId(Long orderId);

    boolean isHealthy();
}