package org.zerock.coffeeorder.auth.service;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.auth.dto.LoginRequest;
import org.zerock.coffeeorder.auth.dto.LoginResponse;
import org.zerock.coffeeorder.auth.dto.SignupRequest;
import org.zerock.coffeeorder.auth.dto.SignupResponse;
import org.zerock.coffeeorder.common.exception.CustomException;
import org.zerock.coffeeorder.common.exception.ErrorCode;
import org.zerock.coffeeorder.common.security.jwt.JwtTokenProvider;
import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.repository.MemberRepository;
import org.zerock.coffeeorder.point.entity.Point;
import org.zerock.coffeeorder.point.repository.PointRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AuthService {

    private final MemberRepository memberRepository;
    private final PointRepository pointRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    @Transactional
    public SignupResponse signup(SignupRequest request) {
        if (memberRepository.existsByEmail(request.email())) {
            throw new CustomException(ErrorCode.DUPLICATE_EMAIL);
        }

        Member member = Member.create(request.name(), request.email(), passwordEncoder.encode(request.password()));
        try {
            memberRepository.save(member);
        } catch (DataIntegrityViolationException e) {
            // existsByEmail 체크와 INSERT 사이에 동시 가입 요청이 끼어드는 race condition에 대한
            // 최종 방어선. members.email unique 제약 위반을 500이 아니라 409로 응답한다.
            throw new CustomException(ErrorCode.DUPLICATE_EMAIL);
        }
        // 회원가입 직후 잔액 0P인 포인트 원장을 함께 만들어, 이후 충전/주문 흐름이
        // 기존 시드 회원과 동일하게 동작하도록 한다
        pointRepository.save(new Point(member));

        return new SignupResponse(member.getId(), member.getName(), member.getEmail());
    }

    public LoginResponse login(LoginRequest request) {
        Member member = memberRepository.findByEmail(request.email())
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_CREDENTIALS));

        if (!passwordEncoder.matches(request.password(), member.getPassword())) {
            throw new CustomException(ErrorCode.INVALID_CREDENTIALS);
        }

        String accessToken = jwtTokenProvider.generateToken(member);
        long expiresInSeconds = jwtTokenProvider.getExpirationMillis() / 1000;

        return new LoginResponse(accessToken, "Bearer", expiresInSeconds);
    }
}
