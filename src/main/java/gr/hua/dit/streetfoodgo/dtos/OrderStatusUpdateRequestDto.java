package gr.hua.dit.streetfoodgo.dtos;

import gr.hua.dit.streetfoodgo.models.OrderStatus;
import jakarta.validation.constraints.NotNull;

public record OrderStatusUpdateRequestDto(
        @NotNull(message = "Η νέα κατάσταση της παραγγελίας είναι υποχρεωτική")
        OrderStatus status
) {}