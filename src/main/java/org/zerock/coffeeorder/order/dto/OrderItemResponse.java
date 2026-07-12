package org.zerock.coffeeorder.order.dto;

public record OrderItemResponse(Long menuId, String name, Integer price, Integer quantity) {
}
