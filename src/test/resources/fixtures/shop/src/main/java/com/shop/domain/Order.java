package com.shop.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "orders")
public class Order extends BaseEntity {

    @ManyToOne
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal total;

    private String status;

    @Transient
    private String temporaryNote;

    protected Order() {
    }

    public Order(Customer customer) {
        this.customer = customer;
    }
}
