package org.zerock.coffeeorder.order.repository;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import org.zerock.coffeeorder.order.entity.OrderItem;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

    /**
     * 인기 메뉴 Redis ZSET 카운트를 검증하기 위한 원본(order_items) 기준 집계 쿼리다
     */
    @Query("select coalesce(sum(oi.quantity), 0) from OrderItem oi "
            + "where oi.menu.id = :menuId and oi.order.orderedAt >= :from and oi.order.orderedAt < :to")
    long sumQuantityByMenuIdAndOrderedAtBetween(@Param("menuId") Long menuId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);
}
