package com.trading.orderservice.repository;

import com.trading.orderservice.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, String> {

    List<Order> findByUserIdOrderByCreatedAtDesc(String userId);

    // Executed buys minus sells that are pending or executed
    @Query("""
            select coalesce(sum(case
                when o.type = com.trading.orderservice.entity.OrderType.BUY
                 and o.status = com.trading.orderservice.entity.OrderStatus.EXECUTED
                    then o.quantity
                when o.type = com.trading.orderservice.entity.OrderType.SELL
                 and o.status <> com.trading.orderservice.entity.OrderStatus.FAILED
                    then -o.quantity
                else 0 end), 0)
            from Order o
            where o.userId = :userId and o.symbol = :symbol
            """)
    long availableShares(@Param("userId") String userId,
                         @Param("symbol") String symbol);
}