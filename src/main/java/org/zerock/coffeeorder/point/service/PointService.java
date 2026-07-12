package org.zerock.coffeeorder.point.service;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.service.MemberService;
import org.zerock.coffeeorder.point.dto.PointChargeResponse;
import org.zerock.coffeeorder.point.entity.Point;
import org.zerock.coffeeorder.point.entity.PointHistory;
import org.zerock.coffeeorder.point.entity.PointHistoryType;
import org.zerock.coffeeorder.point.repository.PointHistoryRepository;
import org.zerock.coffeeorder.point.repository.PointRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PointService {

    private final MemberService memberService;
    private final PointRepository pointRepository;
    private final PointHistoryRepository pointHistoryRepository;

    @Transactional
    public PointChargeResponse charge(Long memberId, Long amount) {
        Member member = memberService.findByIdOrThrow(memberId);

        if (amount == null || amount <= 0) {
            throw new CustomException(ErrorCode.INVALID_AMOUNT);
        }

        pointRepository.chargeBalance(memberId, amount);
        Point point = pointRepository.findByMemberId(memberId)
                .orElseThrow(() -> new IllegalStateException("포인트 정보가 없습니다. memberId=" + memberId));

        pointHistoryRepository.save(PointHistory.builder()
                .member(member)
                .type(PointHistoryType.CHARGE)
                .amount(amount)
                .balanceAfter(point.getBalance())
                .build());

        return new PointChargeResponse(memberId, point.getBalance(), amount, LocalDateTime.now());
    }

    /**
     * 주문·결제 흐름에서 호출되는 포인트 차감. 호출자(order.service.OrderService)의
     * 트랜잭션에 참여해(propagation=REQUIRED 기본값) 주문 저장과 하나의 트랜잭션으로 묶인다.
     */
    @Transactional
    public long deductForOrder(Member member, int amount) {
        Point point = pointRepository.findByMemberIdForUpdate(member.getId())
                .orElseThrow(() -> new IllegalStateException("포인트 정보가 없습니다. memberId=" + member.getId()));
        if (point.getBalance() < amount) {
            throw new CustomException(ErrorCode.INSUFFICIENT_POINT);
        }
        point.deduct(amount);

        pointHistoryRepository.save(PointHistory.builder()
                .member(member)
                .type(PointHistoryType.USE)
                .amount((long) amount)
                .balanceAfter(point.getBalance())
                .build());

        return point.getBalance();
    }
}
