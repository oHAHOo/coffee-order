package org.zerock.coffeeorder.order.dto;

import java.util.List;

public record OrderRequest(Long memberId, List<OrderItemRequest> items) {
}
