package gr.hua.dit.streetfoodgo.dtos;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record StoreRequestDto(
        @NotBlank(message = "Το όνομα του καταστήματος είναι υποχρεωτικό")
        @Size(max = 100, message = "Το όνομα δεν μπορεί να υπερβαίνει τους 100 χαρακτήρες")
        String name,

        @NotBlank(message = "Η διεύθυνση του καταστήματος είναι υποχρεωτική")
        @Size(max = 255, message = "Η διεύθυνση δεν μπορεί να υπερβαίνει τους 255 χαρακτήρες")
        String address,

        @Size(max = 20, message = "Το τηλέφωνο δεν μπορεί να υπερβαίνει τους 20 χαρακτήρες")
        String phone,

        @NotBlank(message = "Η περιοχή είναι υποχρεωτική")
        @Size(max = 100, message = "Η περιοχή δεν μπορεί να υπερβαίνει τους 100 χαρακτήρες")
        String area,

        @NotBlank(message = "Ο τύπος κουζίνας είναι υποχρεωτικός")
        @Size(max = 100, message = "Ο τύπος κουζίνας δεν μπορεί να υπερβαίνει τους 100 χαρακτήρες")
        String cuisineType,

        @NotNull(message = "Η κατάσταση λειτουργίας είναι υποχρεωτική")
        Boolean open,

        @NotNull(message = "Η ελάχιστη αξία παραγγελίας είναι υποχρεωτική")
        @DecimalMin(value = "0.00", message = "Η ελάχιστη αξία παραγγελίας δεν μπορεί να είναι αρνητική")
        BigDecimal minOrderAmount
) {}