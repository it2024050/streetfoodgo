package gr.hua.dit.streetfoodgo.models;

public enum OrderStatus {
    PENDING,
    ACCEPTED,
    PREPARING,
    PENDING_DISPATCH_CONFIRMATION,
    OUT_FOR_DELIVERY,
    COMPLETED,
    REJECTED
}