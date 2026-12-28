package gr.hua.dit.streetfoodgo.ports;

public interface DeliveryPort {

    DeliveryEstimate estimate(Long storeId, String address);

    DispatchResult dispatch(Long orderId, String pickupAddress, String dropoffAddress);
}