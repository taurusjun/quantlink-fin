package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface AccountSnapshotMapper {
    int insert(@Param("accountId") String accountId,
               @Param("balance") double balance,
               @Param("available") double available,
               @Param("margin") double margin,
               @Param("commission") double commission,
               @Param("snapshotAt") long snapshotAtNanos);

    int updateBalances(@Param("accountId") String accountId,
                       @Param("balance") double balance,
                       @Param("available") double available,
                       @Param("margin") double margin);

    int insertPnlSnapshot(@Param("accountId") String accountId,
                          @Param("tradingDay") String tradingDay,
                          @Param("balance") double balance,
                          @Param("available") double available,
                          @Param("margin") double margin,
                          @Param("commission") double commission,
                          @Param("realized") double realized,
                          @Param("unrealized") double unrealized,
                          @Param("fees") double fees,
                          @Param("deposit") double deposit,
                          @Param("withdraw") double withdraw,
                          @Param("preCloseEquity") Double preCloseEquity,
                          @Param("snapshotAt") long snapshotAtNanos);

    Double previousEquity(@Param("accountId") String accountId,
                          @Param("tradingDay") String tradingDay);

    Map<String, Object> pnlComponents(@Param("accountId") String accountId,
                                      @Param("snapshotAt") long snapshotAtNanos);

    List<Map<String, Object>> listPositions(@Param("accountId") String accountId);

    Map<String, Object> latest(@Param("accountId") String accountId);
}
