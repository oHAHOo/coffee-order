package org.zerock.coffeeorder.order.kafka;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * order.paid를 구독해 주문 내역(사용자 식별값, 메뉴ID, 결제금액)을 Mock 데이터 수집
 * 플랫폼으로 전송한다. 여기서는 예외를 삼키지 않고 그대로 던진다 — KafkaConfig의
 * kafkaErrorHandler가 재시도 후 실패하면 order.paid.DLT로 옮겨준다.
 */
@Slf4j
@Component
public class OrderEventConsumer {

    private final ObjectMapper objectMapper;
    private final RestClient restClient = RestClient.create();
    private final String mockOrderCollectorUrl;

    public OrderEventConsumer(ObjectMapper objectMapper,
            @Value("${mock.order-collector.url}") String mockOrderCollectorUrl) {
        this.objectMapper = objectMapper;
        this.mockOrderCollectorUrl = mockOrderCollectorUrl;
    }

    @KafkaListener(
            topics = "order.paid",
            groupId = "order-event-consumer",
            containerFactory = "stringConcurrentKafkaListenerContainerFactory")
    public void consume(String payload) {
        OrderPaidMessage message = objectMapper.readValue(payload, OrderPaidMessage.class);

        restClient.post()
                .uri(mockOrderCollectorUrl)
                .contentType(MediaType.APPLICATION_JSON)
                .body(message)
                .retrieve()
                .toBodilessEntity();

        log.info("Mock 데이터 수집 플랫폼 전송 성공: {}", message);
    }
}
