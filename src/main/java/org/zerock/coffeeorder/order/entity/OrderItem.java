package org.zerock.coffeeorder.order.entity;

import org.zerock.coffeeorder.menu.entity.Menu;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "order_items")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "menu_id", nullable = false)
    private Menu menu;

    @Column(name = "menu_name_snapshot", nullable = false, length = 50)
    private String menuNameSnapshot;

    @Column(name = "price_snapshot", nullable = false)
    private Integer priceSnapshot;

    @Column(nullable = false)
    private Integer quantity;

    public OrderItem(Menu menu, Integer quantity) {
        this.menu = menu;
        this.menuNameSnapshot = menu.getName();
        this.priceSnapshot = menu.getPrice();
        this.quantity = quantity;
    }

    void assignOrder(Order order) {
        this.order = order;
    }

    public int getLineTotal() {
        return this.priceSnapshot * this.quantity;
    }
}
