package org.zerock.coffeeorder.order.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.service.MemberService;
import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.repository.MenuRepository;
import org.zerock.coffeeorder.order.dto.OrderItemRequest;
import org.zerock.coffeeorder.order.dto.OrderItemResponse;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.dto.OrderResponse;
import org.zerock.coffeeorder.order.entity.Order;
import org.zerock.coffeeorder.order.entity.OrderItem;
import org.zerock.coffeeorder.order.repository.OrderRepository;
import org.zerock.coffeeorder.point.service.PointService;

import lombok.RequiredArgsConstructor;

/**
 * 예외적으로 member.service, menu.repository, point.service를 함께 호출해
 * 메뉴 확인 -> 포인트 차감 -> 주문 저장을 하나의 트랜잭션으로 묶는다(docs/CLAUDE.md 7절 규칙 4).
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private final MemberService memberService;
    private final MenuRepository menuRepository;
    private final PointService pointService;
    private final OrderRepository orderRepository;

    @Transactional
    public OrderResponse placeOrder(OrderRequest request) {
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
}
