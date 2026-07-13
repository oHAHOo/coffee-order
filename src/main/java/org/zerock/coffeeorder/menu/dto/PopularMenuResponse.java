package org.zerock.coffeeorder.menu.dto;

public record PopularMenuResponse(
	int rank,
	Long menuId,
	String name,
	Long orderCount
) {
}
