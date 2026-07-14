package org.zerock.coffeeorder.order.kafka;

public record OrderPaidMessage(Long memberId, Long menuId, int paidAmount, int quantity) {
}
