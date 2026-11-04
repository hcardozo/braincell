package com.shop.service;

import com.shop.domain.Customer;
import com.shop.domain.Order;
import com.shop.repository.CustomerRepository;
import com.shop.repository.OrderRepository;
import com.shop.web.dto.OrderRequest;
import com.shop.web.dto.OrderResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final JdbcTemplate jdbcTemplate;

    public OrderServiceImpl(OrderRepository orderRepository, CustomerRepository customerRepository,
                            JdbcTemplate jdbcTemplate) {
        this.orderRepository = orderRepository;
        this.customerRepository = customerRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public OrderResponse findOrder(Long id) {
        return toResponse(orderRepository.findById(id).orElseThrow());
    }

    @Override
    public OrderResponse create(OrderRequest request) {
        Customer customer = findCustomer(request.email());
        Order order = new Order(customer);
        return toResponse(orderRepository.save(order));
    }

    @Override
    public List<Map<String, Object>> report(String status) {
        String sql = "SELECT * FROM orders WHERE status = '" + status + "'";
        return jdbcTemplate.queryForList(sql);
    }

    public Integer countByStatus(String status) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM orders WHERE status = ?", Integer.class, status);
    }

    private Customer findCustomer(String email) {
        return customerRepository.findByEmail(email).orElseThrow();
    }

    private OrderResponse toResponse(Order order) {
        return new OrderResponse(order.getId());
    }
}
