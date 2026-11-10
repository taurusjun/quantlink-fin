package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface StrategyOrderExpiryMapper {
    List<Map<String, Object>> listStaleOrders(@Param("orderTtlSeconds") long orderTtlSeconds);

    int cancelOrder(@Param("clientOrderId") long clientOrderId);

    int updateOrderStatus(@Param("status") String status,
                          @Param("clientOrderId") long clientOrderId);
}
