package gr.hua.dit.streetfoodgo.dtos;

import gr.hua.dit.streetfoodgo.models.DeliveryType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

public record OrderRequestDto(
        @NotNull(message = "Το ID του καταστήματος είναι υποχρεωτικό")
        @Positive(message = "Το ID του καταστήματος πρέπει να είναι θετικός αριθμός")
        Long storeId,

        @NotNull(message = "Ο τύπος παραλαβής/παράδοσης είναι υποχρεωτικός")
        DeliveryType deliveryType,

        @Size(max = 255, message = "Η διεύθυνση παράδοσης δεν μπορεί να υπερβαίνει τους 255 χαρακτήρες")
        String deliveryAddress,

        @NotEmpty(message = "Η παραγγελία πρέπει να περιέχει τουλάχιστον ένα προϊόν")
        List<@Valid OrderItemRequestDto> items
) {}