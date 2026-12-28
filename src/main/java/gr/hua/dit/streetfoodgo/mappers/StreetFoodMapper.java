package gr.hua.dit.streetfoodgo.mappers;

import gr.hua.dit.streetfoodgo.dtos.OrderItemResponseDto;
import gr.hua.dit.streetfoodgo.dtos.OrderResponseDto;
import gr.hua.dit.streetfoodgo.dtos.ProductResponseDto;
import gr.hua.dit.streetfoodgo.dtos.StoreResponseDto;
import gr.hua.dit.streetfoodgo.models.Order;
import gr.hua.dit.streetfoodgo.models.OrderItem;
import gr.hua.dit.streetfoodgo.models.Product;
import gr.hua.dit.streetfoodgo.models.Store;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

@Component
public class StreetFoodMapper {

    public ProductResponseDto toProductResponseDto(Product product) {
        return new ProductResponseDto(
                product.getId(),
                product.getStore().getId(),
                product.getName(),
                product.getDescription(),
                product.getPrice(),
                product.isAvailable()
        );
    }

    public StoreResponseDto toStoreResponseDto(Store store) {
        return new StoreResponseDto(
                store.getId(),
                store.getOwner().getId(),
                store.getOwner().getFullName(),
                store.getName(),
                store.getAddress(),
                store.getPhone(),
                store.getArea(),
                store.getCuisineType(),
                store.isOpen(),
                store.getMinOrderAmount()
        );
    }

    public OrderItemResponseDto toOrderItemResponseDto(OrderItem item) {
        BigDecimal subtotal = item.getUnitPrice()
                .multiply(BigDecimal.valueOf(item.getQuantity()));

        return new OrderItemResponseDto(
                item.getId(),
                item.getProduct().getId(),
                item.getProduct().getName(),
                item.getQuantity(),
                item.getUnitPrice(),
                subtotal
        );
    }

    public OrderResponseDto toOrderResponseDto(Order order) {
        List<OrderItemResponseDto> itemDtos = order.getItems().stream()
                .map(this::toOrderItemResponseDto)
                .toList();

        return new OrderResponseDto(
                order.getId(),
                order.getCustomer().getId(),
                order.getCustomer().getFullName(),
                order.getStore().getId(),
                order.getStore().getName(),
                order.getDeliveryType(),
                order.getDeliveryAddress(),
                order.getStatus(),
                order.getDeliveryFee(),
                order.getEstimatedDeliveryMinutes(),
                order.getDeliveryTrackingId(),
                order.getDeliveryStatusNote(),
                order.getTotalAmount(),
                order.getCreatedAt(),
                itemDtos
        );
    }
}