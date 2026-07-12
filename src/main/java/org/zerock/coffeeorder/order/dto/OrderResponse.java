package org.zerock.coffeeorder.order.dto;

import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long orderId,
        String status,
        Integer totalPrice,
        Long balanceAfter,
        LocalDateTime orderedAt,
        List<OrderItemResponse> items) {
}
