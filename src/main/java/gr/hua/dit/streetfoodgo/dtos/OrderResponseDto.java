package gr.hua.dit.streetfoodgo.dtos;

import gr.hua.dit.streetfoodgo.models.DeliveryType;
import gr.hua.dit.streetfoodgo.models.OrderStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderResponseDto(
        Long id,
        Long customerId,
        String customerName,
        Long storeId,
        String storeName,
        DeliveryType deliveryType,
        String deliveryAddress,
        OrderStatus status,
        BigDecimal totalAmount,
        LocalDateTime createdAt,
        List<OrderItemResponseDto> items
) {}