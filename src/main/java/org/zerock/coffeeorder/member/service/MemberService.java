package org.zerock.coffeeorder.member.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.repository.MemberRepository;

import lombok.RequiredArgsConstructor;

/**
 * 회원가입/로그인 API가 없으므로 컨트롤러 없이, 다른 도메인이 memberId 존재 여부를
 * 확인할 때 공용으로 호출하는 최소 기능만 제공한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberService {

    private final MemberRepository memberRepository;

    public Member findByIdOrThrow(Long memberId) {
        if (memberId == null) {
            throw new CustomException(ErrorCode.MEMBER_NOT_FOUND);
        }
        return memberRepository.findById(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
    }
}
