package org.zerock.coffeeorder.point.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import org.zerock.coffeeorder.point.entity.PointHistory;

public interface PointHistoryRepository extends JpaRepository<PointHistory, Long> {
}
