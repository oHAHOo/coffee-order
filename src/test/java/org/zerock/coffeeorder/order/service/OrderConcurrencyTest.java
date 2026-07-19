package org.zerock.coffeeorder.order.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.repository.MemberRepository;
import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.entity.MenuStatus;
import org.zerock.coffeeorder.menu.repository.MenuRepository;
import org.zerock.coffeeorder.order.dto.OrderItemRequest;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.point.entity.Point;
import org.zerock.coffeeorder.point.repository.PointRepository;
import org.zerock.coffeeorder.point.service.PointService;

/**
 * 같은 회원이 동시에 여러 번 주문·결제를 요청해도 포인트가 이중 차감되지 않는지 검증한다.
 * 로컬 MySQL/Redis(local 프로필)에 실제로 접속해 동작하므로, 테스트용 DB/Redis가
 * 떠 있는 상태에서만 통과한다. OrderService를 HTTP/인증 계층 없이 직접 호출하므로
 * memberId는 시드 데이터(data.sql)의 기존 회원 것을 그대로 사용한다.
 */
@SpringBootTest
@ActiveProfiles("local")
class OrderConcurrencyTest {

    private static final int THREAD_COUNT = 100;
    private static final long CHARGE_AMOUNT = 1_000_000L;

    @Autowired
    private OrderService orderService;

    @Autowired
    private PointService pointService;

    @Autowired
    private PointRepository pointRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MenuRepository menuRepository;

    private Long memberId;
    private Long menuId;
    private int quantity;
    private long balanceBeforeOrder;

    @BeforeEach
    void setUp() {
        Member member = memberRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("테스트용 회원이 없습니다. data.sql 시드를 확인하세요."));
        Menu menu = menuRepository.findAllByStatus(MenuStatus.ON_SALE, PageRequest.of(0, 1)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("판매 중인 메뉴가 없습니다. data.sql 시드를 확인하세요."));

        memberId = member.getId();
        menuId = menu.getId();

        // 잔액이 얼마가 남아있든 상관없이 여유 있게 충전해서, 딱 1건만 성공할 수 있는
        // 수량을 계산할 수 있는 상태로 만든다.
        pointService.charge(memberId, CHARGE_AMOUNT);
        balanceBeforeOrder = currentBalance();

        // quantity * price <= balanceBeforeOrder < (quantity + 1) * price 가 되도록 고른다.
        // 즉 동시에 여러 건이 들어와도 정확히 1건만 성공할 수 있는 수량이다.
        quantity = (int) (balanceBeforeOrder / menu.getPrice());
        assertTrue(quantity >= 1, "테스트를 위한 최소 잔액이 부족합니다.");
    }

    @Test
    void 동시에_여러_번_주문해도_포인트는_한_번만_차감된다() throws InterruptedException {
        OrderRequest request = new OrderRequest(List.of(new OrderItemRequest(menuId, quantity)));

        ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
        CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger failCount = new AtomicInteger();

        for (int i = 0; i < THREAD_COUNT; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    orderService.placeOrder(memberId, request);
                    successCount.incrementAndGet();
                } catch (CustomException e) {
                    // 포인트 부족(INSUFFICIENT_POINT) 또는 락 획득 실패(CONCURRENT_REQUEST)는
                    // 정상적으로 거절된 것이므로 실패로 처리하지 않는다.
                    failCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(); // 모든 스레드가 대기 상태가 될 때까지 기다렸다가
        startLatch.countDown(); // 한 번에 동시에 출발시킨다.
        doneLatch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        assertEquals(THREAD_COUNT, successCount.get() + failCount.get(), "모든 요청이 응답을 받아야 한다.");
        assertEquals(1, successCount.get(), "동시 요청 중 정확히 1건만 성공해야 한다.");

        long expectedBalance = balanceBeforeOrder - (long) quantity * menuPrice();
        assertEquals(expectedBalance, currentBalance(), "최종 잔액은 성공한 1건만큼만 차감되어야 한다.");
    }

    private long currentBalance() {
        return pointRepository.findByMemberId(memberId)
                .map(Point::getBalance)
                .orElseThrow();
    }

    private int menuPrice() {
        return menuRepository.findById(menuId).orElseThrow().getPrice();
    }
}
