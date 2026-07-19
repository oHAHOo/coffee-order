package org.zerock.coffeeorder.order.service;

import java.util.concurrent.TimeUnit;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.dto.OrderResponse;

import lombok.RequiredArgsConstructor;

/**
 * 결제(포인트 차감) 동시성 제어를 위한 Redis 분산락 오케스트레이션만 담당한다.
 * 실제 DB 트랜잭션(메뉴 확인 -> 포인트 차감 -> 주문 저장)은 OrderTransactionService가
 * 별도 빈으로 처리한다.
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private static final long LOCK_WAIT_SECONDS = 3;

    private final RedissonClient redissonClient;
    private final OrderTransactionService orderTransactionService;

    public OrderResponse placeOrder(Long memberId, OrderRequest request) {
        RLock lock = redissonClient.getLock("lock:point:" + memberId);

        boolean acquired;
        try {
            acquired = lock.tryLock(LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CustomException(ErrorCode.CONCURRENT_REQUEST);
        }

        if (!acquired) {
            // DB에 전혀 접근하지 않고 즉시 반환
            throw new CustomException(ErrorCode.CONCURRENT_REQUEST);
        }

        try {
            return orderTransactionService.placeOrder(memberId, request);
        } finally {
            // 커밋이 끝난 뒤에 락을 풀어야 "락은 풀렸는데 아직 커밋 전"인 찰나에
            // 다른 요청이 옛날 잔액을 보는 일을 막을 수 있다.
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
