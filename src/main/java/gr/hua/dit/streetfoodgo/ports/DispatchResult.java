package gr.hua.dit.streetfoodgo.ports;

public record DispatchResult(
        String trackingId,
        Long orderId,
        String status,
        String assignedAt
) {}