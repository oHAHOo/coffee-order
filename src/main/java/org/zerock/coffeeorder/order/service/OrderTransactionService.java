package org.zerock.coffeeorder.order.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.service.MemberService;
import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.repository.MenuRepository;
import org.zerock.coffeeorder.menu.repository.PopularMenuRedisRepository;
import org.zerock.coffeeorder.order.dto.OrderItemRequest;
import org.zerock.coffeeorder.order.dto.OrderItemResponse;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.dto.OrderResponse;
import org.zerock.coffeeorder.order.entity.Order;
import org.zerock.coffeeorder.order.entity.OrderItem;
import org.zerock.coffeeorder.order.repository.OrderRepository;
import org.zerock.coffeeorder.point.service.PointService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 락 획득 이후의 실제 DB 트랜잭션을 담당한다. OrderService가 Redisson 락을 잡은 뒤에만
 * 호출하며, 별도 빈으로 분리해 Spring 프록시를 정상적으로 거치게 한다(self-invocation 회피).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class OrderTransactionService {

    private final MemberService memberService;
    private final MenuRepository menuRepository;
    private final PointService pointService;
    private final OrderRepository orderRepository;
    private final PopularMenuRedisRepository popularMenuRedisRepository;

    @Transactional
    OrderResponse placeOrder(OrderRequest request) {
        Member member = memberService.findByIdOrThrow(request.memberId());
        List<NormalizedOrderItem> items = validateAndNormalizeItems(request.items());

        int totalPrice = 0;
        List<MenuLine> lines = new ArrayList<>();
        for (NormalizedOrderItem item : items) {
            Menu menu = menuRepository.findById(item.menuId())
                    .orElseThrow(() -> new CustomException(ErrorCode.MENU_NOT_FOUND));
            if (!menu.isOnSale()) {
                throw new CustomException(ErrorCode.MENU_SOLD_OUT);
            }
            totalPrice += menu.getPrice() * item.quantity();
            lines.add(new MenuLine(menu, item.quantity()));
        }

        long balanceAfter = pointService.deductForOrder(member, totalPrice);

        Order order = new Order(member, totalPrice);
        List<OrderItemResponse> itemResponses = new ArrayList<>();
        for (MenuLine line : lines) {
            order.addOrderItem(new OrderItem(line.menu(), line.quantity()));
            itemResponses.add(new OrderItemResponse(line.menu().getId(), line.menu().getName(),
                    line.menu().getPrice(), line.quantity()));
        }
        orderRepository.save(order);
        registerPopularMenuUpdate(lines);

        return new OrderResponse(order.getId(), order.getStatus().name(), order.getTotalPrice(),
                balanceAfter, order.getOrderedAt(), itemResponses);
    }

    private List<NormalizedOrderItem> validateAndNormalizeItems(List<OrderItemRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new CustomException(ErrorCode.INVALID_REQUEST);
        }
        return items.stream()
                .map(item -> {
                    if (item.menuId() == null) {
                        throw new CustomException(ErrorCode.INVALID_REQUEST);
                    }
                    int quantity = item.quantity() == null ? 1 : item.quantity();
                    if (quantity < 1) {
                        throw new CustomException(ErrorCode.INVALID_REQUEST);
                    }
                    return new NormalizedOrderItem(item.menuId(), quantity);
                })
                .toList();
    }

    private record MenuLine(Menu menu, int quantity) {
    }

    /**
     * 인기 메뉴 Redis ZSET(popular:menu:{yyyyMMdd}) 갱신을 예약한다.
     *
     * 여기서 popularMenuRedisRepository.incrementScore(...)를 바로 호출하지 않는 이유:
     * placeOrder()는 @Transactional 메서드라서, orderRepository.save() 직후 곧바로 Redis를
     * 갱신하면 그 뒤 다른 이유로 트랜잭션이 롤백될 때 "주문은 취소됐는데 인기 메뉴 카운트는
     * 이미 올라간" 정합성 문제가 생긴다. 그래서 TransactionSynchronization을 등록해두고,
     * 실제 갱신(afterCommit)은 DB 커밋이 확정된 뒤로 미룬다.
     *
     * Redis 갱신 자체는 결제 성공 여부와 완전히 분리된 best-effort 작업이므로, 실패해도
     * 로그만 남기고 이미 커밋된 주문에는 영향을 주지 않는다.
     *
     * @param lines 이번 주문에 담긴 (메뉴, 수량) 목록. placeOrder()에서 메뉴 조회·품절
     *              검증까지 끝낸 상태이므로 여기서는 그대로 신뢰하고 사용한다.
     */
    private void registerPopularMenuUpdate(List<MenuLine> lines) {
        // 트랜잭션이 없는 상태(예: 트랜잭션 없이 이 메서드를 직접 호출하는 테스트 코드)에서
        // registerSynchronization()을 부르면 IllegalStateException이 터지므로 방어한다.
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                LocalDate today = LocalDate.now();
                for (MenuLine line : lines) {
                    try {
                        popularMenuRedisRepository.incrementScore(today, line.menu().getId(), line.quantity());
                    } catch (Exception e) {
                        log.warn("Redis 카운터 갱신 실패: menuId={}", line.menu().getId(), e);
                    }
                }
            }
        });
    }
}
