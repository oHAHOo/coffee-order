package org.zerock.coffeeorder.member.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import org.zerock.coffeeorder.member.entity.Member;

public interface MemberRepository extends JpaRepository<Member, Long> {
}
