package org.zerock.coffeeorder.menu.kafka;

import java.time.LocalDate;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.zerock.coffeeorder.menu.repository.PopularMenuRedisRepository;
import org.zerock.coffeeorder.order.kafka.OrderPaidMessage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class PopluarMenuKafkaConsumer {

	private final PopularMenuRedisRepository popularMenuRedisRepository;
	private final ObjectMapper objectMapper;

	@KafkaListener(
		topics = "order.paid",
		groupId = "menu-popular-ranking-consumer",
		containerFactory = "stringConcurrentKafkaListenerContainerFactory")
	public void consume(String payload) {
		try {
			OrderPaidMessage event = objectMapper.readValue(payload, OrderPaidMessage.class);

			popularMenuRedisRepository.incrementScore(LocalDate.now(), event.menuId(), event.quantity());
		} catch (Exception e) {
			log.warn("order.paid 메시지 처리 실패: payload={}", payload, e);
		}
	}
}
