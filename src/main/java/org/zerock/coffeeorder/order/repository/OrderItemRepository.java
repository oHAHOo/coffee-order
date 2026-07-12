package org.zerock.coffeeorder.order.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import org.zerock.coffeeorder.order.entity.OrderItem;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
}
