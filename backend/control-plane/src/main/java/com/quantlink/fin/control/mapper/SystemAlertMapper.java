package com.quantlink.fin.control.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface SystemAlertMapper {
    int raise(@Param("name") String name,
              @Param("severity") String severity,
              @Param("message") String message,
              @Param("value") double value,
              @Param("runbookUrl") String runbookUrl);

    int resolve(@Param("name") String name);

    List<Map<String, Object>> list(@Param("status") String status);

    Map<String, Object> find(@Param("id") long id);

    int ack(@Param("id") long id, @Param("ackedBy") String ackedBy);

    int silence(@Param("id") long id, @Param("minutes") int minutes,
                @Param("silencedBy") String silencedBy);

    int resolveById(@Param("id") long id);
}
