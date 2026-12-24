package gr.hua.dit.streetfoodgo.dtos;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record ProductRequestDto(
        @NotBlank(message = "Το όνομα του προϊόντος είναι υποχρεωτικό")
        @Size(max = 100, message = "Το όνομα δεν μπορεί να υπερβαίνει τους 100 χαρακτήρες")
        String name,

        @Size(max = 500, message = "Η περιγραφή δεν μπορεί να υπερβαίνει τους 500 χαρακτήρες")
        String description,

        @NotNull(message = "Η τιμή είναι υποχρεωτική")
        @DecimalMin(value = "0.01", message = "Η τιμή πρέπει να είναι μεγαλύτερη από 0")
        BigDecimal price,

        @NotNull(message = "Η κατάσταση διαθεσιμότητας είναι υποχρεωτική")
        Boolean available
) {}