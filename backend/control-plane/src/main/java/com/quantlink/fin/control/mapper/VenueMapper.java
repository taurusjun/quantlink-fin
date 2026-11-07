package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface VenueMapper {
    List<Map<String, Object>> listAll();

    int insert(@Param("row") Map<String, Object> row);

    int update(@Param("row") Map<String, Object> row);
}
