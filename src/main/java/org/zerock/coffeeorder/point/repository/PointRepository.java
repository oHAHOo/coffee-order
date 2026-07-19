package org.zerock.coffeeorder.point.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import org.zerock.coffeeorder.point.entity.Point;

public interface PointRepository extends JpaRepository<Point, Long> {

    Optional<Point> findByMemberId(Long memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Point p where p.member.id = :memberId")
    Optional<Point> findByMemberIdForUpdate(@Param("memberId") Long memberId);

    @Modifying
    @Query("update Point p set p.balance = p.balance + :amount where p.member.id = :memberId")
    int chargeBalance(@Param("memberId") Long memberId, @Param("amount") long amount);
}
