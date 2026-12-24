package gr.hua.dit.streetfoodgo.dtos;

import java.math.BigDecimal;

public record StoreResponseDto(
        Long id,
        Long ownerId,
        String ownerName,
        String name,
        String address,
        String phone,
        String area,
        String cuisineType,
        boolean open,
        BigDecimal minOrderAmount
) {}