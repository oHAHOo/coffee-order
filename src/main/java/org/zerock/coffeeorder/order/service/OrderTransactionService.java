package org.zerock.coffeeorder.order.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.kafka.core.KafkaTemplate;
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
import org.zerock.coffeeorder.order.dto.OrderItemRequest;
import org.zerock.coffeeorder.order.dto.OrderItemResponse;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.dto.OrderResponse;
import org.zerock.coffeeorder.order.entity.Order;
import org.zerock.coffeeorder.order.entity.OrderItem;
import org.zerock.coffeeorder.order.kafka.OrderPaidMessage;
import org.zerock.coffeeorder.order.repository.OrderRepository;
import org.zerock.coffeeorder.point.service.PointService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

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
	private final KafkaTemplate<String, String> kafkaTemplate;
	private final ObjectMapper objectMapper;

	@Transactional
	OrderResponse placeOrder(Long memberId, OrderRequest request) {
		Member member = memberService.findByIdOrThrow(memberId);
		List<NormalizedOrderItem> items = validateAndNormalizeItems(request.items());

		long totalPriceLong = 0;
		List<MenuLine> lines = new ArrayList<>();
		for (NormalizedOrderItem item : items) {
			Menu menu = menuRepository.findById(item.menuId())
				.orElseThrow(() -> new CustomException(ErrorCode.MENU_NOT_FOUND));
			if (!menu.isOnSale()) {
				throw new CustomException(ErrorCode.MENU_SOLD_OUT);
			}
			totalPriceLong += (long) menu.getPrice() * item.quantity();
			lines.add(new MenuLine(menu, item.quantity()));
		}
		if (totalPriceLong > Integer.MAX_VALUE) {
			throw new CustomException(ErrorCode.INVALID_REQUEST);
		}
		int totalPrice = (int) totalPriceLong;

		long balanceAfter = pointService.deductForOrder(member, totalPrice);

		Order order = new Order(member, totalPrice);
		List<OrderItemResponse> itemResponses = new ArrayList<>();
		for (MenuLine line : lines) {
			order.addOrderItem(new OrderItem(line.menu(), line.quantity()));
			itemResponses.add(new OrderItemResponse(line.menu().getId(), line.menu().getName(),
				line.menu().getPrice(), line.quantity()));
		}
		orderRepository.save(order);
		registerOrderPaidEvent(member.getId(), order.getId(), lines);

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

	/**
	 * 주문 내역을 order.paid 토픽으로 발행한다. registerPopularMenuUpdate와 동일한 이유로
	 * 커밋 이후(afterCommit)에, 실패해도 로그만 남기는 best-effort로 처리한다.
	 * 메시지 키는 orderId로 고정해, 프로듀서 재시도로 중복 발행되더라도 컨슈머가 같은
	 * 파티션에서 순서대로 받아 멱등 처리할 수 있게 한다. 항목(메뉴)별로 한 건씩 발행한다.
	 */
	private void registerOrderPaidEvent(Long memberId, Long orderId, List<MenuLine> lines) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				String key = String.valueOf(orderId);
				for (MenuLine line : lines) {
					try {
						int paidAmount = line.menu().getPrice() * line.quantity();
						OrderPaidMessage message = new OrderPaidMessage(memberId, line.menu().getId(), paidAmount,
							line.quantity());
						String payload = objectMapper.writeValueAsString(message);
						kafkaTemplate.send("order.paid", key, payload);
					} catch (Exception e) {
						log.warn("order.paid 발행 실패: orderId={}, menuId={}", orderId, line.menu().getId(), e);
					}
				}
			}
		});
	}

	private record MenuLine(Menu menu, int quantity) {
	}
}
