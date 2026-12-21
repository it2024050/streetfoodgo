package gr.hua.dit.streetfoodgo.dtos;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record OrderItemRequestDto(
        @NotNull(message = "Το ID του προϊόντος είναι υποχρεωτικό")
        @Positive(message = "Το ID του προϊόντος πρέπει να είναι θετικός αριθμός")
        Long productId,

        @NotNull(message = "Η ποσότητα είναι υποχρεωτική")
        @Min(value = 1, message = "Η ποσότητα πρέπει να είναι τουλάχιστον 1")
        Integer quantity
) {}