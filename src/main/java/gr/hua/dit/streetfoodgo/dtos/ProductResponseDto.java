package gr.hua.dit.streetfoodgo.dtos;

import java.math.BigDecimal;

public record ProductResponseDto(
        Long id,
        Long storeId,
        String name,
        String description,
        BigDecimal price,
        boolean available
) {}