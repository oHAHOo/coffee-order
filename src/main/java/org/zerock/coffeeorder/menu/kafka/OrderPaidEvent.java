package org.zerock.coffeeorder.menu.kafka;

public record OrderPaidEvent (Long menuId, int quantity) {
}
