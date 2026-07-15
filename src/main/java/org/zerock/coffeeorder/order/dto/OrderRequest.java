package org.zerock.coffeeorder.order.dto;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;

public record OrderRequest(
	Long memberId,
	@NotEmpty List<OrderItemRequest> items) {
}
