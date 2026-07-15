package org.zerock.coffeeorder.mock;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.extern.slf4j.Slf4j;

/**
 * 실제 외부 데이터 수집 플랫폼이 없어서, order.paid Consumer가 보낼 요청을 받아주는
 * 가짜 엔드포인트다. 받은 내용을 로그로만 남기고 200을 반환한다.
 */
@Slf4j
@RestController
@RequestMapping("/mock/order-events")
public class MockOrderCollectorController {

    @PostMapping
    public ResponseEntity<Void> receive(@RequestBody Map<String, Object> body) {
        log.info("Mock 데이터 수집 플랫폼 수신: {}", body);
        return ResponseEntity.ok().build();
    }
}
