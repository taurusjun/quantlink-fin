package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AccountConfigMapper {
    List<Map<String, Object>> listTradingAccounts();

    Integer countVenue(@Param("venueId") String venueId);

    Map<String, Object> findAccount(@Param("id") String id);

    int upsertAccount(@Param("id") String id,
                      @Param("name") String name,
                      @Param("broker") String broker,
                      @Param("balance") Double balance,
                      @Param("available") Double available,
                      @Param("margin") Double margin,
                      @Param("accountType") String accountType,
                      @Param("venueId") String venueId,
                      @Param("investorId") String investorId,
                      @Param("brokerId") String brokerId,
                      @Param("active") boolean active,
                      @Param("status") String status);
}
