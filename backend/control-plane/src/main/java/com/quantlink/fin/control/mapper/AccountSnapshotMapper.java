package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

@Mapper
public interface AccountSnapshotMapper {
    int insert(@Param("accountId") String accountId,
               @Param("balance") double balance,
               @Param("available") double available,
               @Param("margin") double margin,
               @Param("commission") double commission,
               @Param("snapshotAt") long snapshotAtNanos);

    int insertPnlSnapshot(@Param("accountId") String accountId,
                          @Param("balance") double balance,
                          @Param("available") double available,
                          @Param("margin") double margin,
                          @Param("commission") double commission,
                          @Param("realized") double realized,
                          @Param("fees") double fees,
                          @Param("snapshotAt") long snapshotAtNanos);

    Map<String, Object> pnlComponents(@Param("accountId") String accountId,
                                      @Param("snapshotAt") long snapshotAtNanos);

    Map<String, Object> latest(@Param("accountId") String accountId);
}
