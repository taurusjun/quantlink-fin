package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface OrderLifecycleMapper {
    int markStaleNewOrders(@Param("ackTimeoutSeconds") long ackTimeoutSeconds);

    List<Map<String, Object>> listFailedCancels();

    int updateCancelAttempt(@Param("status") String status,
                            @Param("clientOrderId") long clientOrderId);
}
