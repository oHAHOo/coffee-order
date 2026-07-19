package org.zerock.coffeeorder.point.dto;

import java.time.LocalDateTime;

public record PointChargeResponse(Long memberId, Long balance, Long chargedAmount, LocalDateTime chargedAt) {
}
