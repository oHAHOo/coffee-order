package org.zerock.coffeeorder.order.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

public record OrderRequest(
	Long memberId,
	@Valid @NotEmpty List<OrderItemRequest> items) {
}
