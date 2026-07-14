package org.zerock.coffeeorder.menu.repository;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.entity.MenuStatus;

public interface MenuRepository extends JpaRepository<Menu, Long> {

    List<Menu> findAllByStatus(MenuStatus status, Pageable pageable);

    List<Menu> findAllByIdIn(List<Long> ids);
}
