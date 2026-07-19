package org.zerock.coffeeorder.order.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import org.zerock.coffeeorder.order.entity.Order;

public interface OrderRepository extends JpaRepository<Order, Long> {
}
