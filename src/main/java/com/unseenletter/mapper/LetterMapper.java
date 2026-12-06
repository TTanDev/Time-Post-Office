package com.unseenletter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.unseenletter.entity.Letter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface LetterMapper extends BaseMapper<Letter> {

    /**
     * 统计查询合并：一次查询获取所有统计数据
     */
    @Select("SELECT " +
            "COUNT(*) AS totalLetters, " +
            "SUM(CASE WHEN create_time >= #{startOfDay} AND create_time <= #{endOfDay} THEN 1 ELSE 0 END) AS todayNew, " +
            "SUM(CASE WHEN create_time >= #{startYesterday} AND create_time <= #{endYesterday} THEN 1 ELSE 0 END) AS yesterdayNew, " +
            "SUM(CASE WHEN COALESCE(second_review_time, audit_time) >= #{startOfDay} AND COALESCE(second_review_time, audit_time) <= #{endOfDay} AND status IN (1, 2) THEN 1 ELSE 0 END) AS todayApproved, " +
            "SUM(CASE WHEN COALESCE(second_review_time, audit_time) >= #{startYesterday} AND COALESCE(second_review_time, audit_time) <= #{endYesterday} AND status IN (1, 2) THEN 1 ELSE 0 END) AS yesterdayApproved, " +
            "SUM(CASE WHEN COALESCE(second_review_time, audit_time) >= #{startOfDay} AND COALESCE(second_review_time, audit_time) <= #{endOfDay} AND status = 3 THEN 1 ELSE 0 END) AS todayBlocked, " +
            "SUM(CASE WHEN COALESCE(second_review_time, audit_time) >= #{startYesterday} AND COALESCE(second_review_time, audit_time) <= #{endYesterday} AND status = 3 THEN 1 ELSE 0 END) AS yesterdayBlocked, " +
            "SUM(CASE WHEN create_time >= #{startOfDay} AND create_time <= #{endOfDay} AND is_flagged = 1 THEN 1 ELSE 0 END) AS todayFlagged, " +
            "SUM(CASE WHEN status = 4 AND (second_review_status IS NULL OR second_review_status = 0) THEN 1 ELSE 0 END) AS pendingReview, " +
            "SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END) AS pendingAudit, " +
            "SUM(CASE WHEN status = 2 THEN 1 ELSE 0 END) AS deliveredLetters, " +
            "SUM(CASE WHEN status = 2 AND ((delivered_time >= #{startOfDay} AND delivered_time <= #{endOfDay}) OR (delivered_time IS NULL AND scheduled_time >= #{startOfDay} AND scheduled_time <= #{endOfDay})) THEN 1 ELSE 0 END) AS todayDelivered " +
            "FROM letters")
    Map<String, Object> getStatistics(@Param("startOfDay") LocalDateTime startOfDay,
                                      @Param("endOfDay") LocalDateTime endOfDay,
                                      @Param("startYesterday") LocalDateTime startYesterday,
                                      @Param("endYesterday") LocalDateTime endYesterday);

    /**
     * 趋势查询：一次查询获取指定天数内每天的信件数
     */
    @Select("SELECT date, SUM(newCount) AS newCount, SUM(approvedCount) AS approvedCount, SUM(blockedCount) AS blockedCount " +
            "FROM (" +
            "  SELECT DATE(create_time) AS date, COUNT(*) AS newCount, 0 AS approvedCount, 0 AS blockedCount " +
            "  FROM letters WHERE create_time >= #{startDate} GROUP BY DATE(create_time) " +
            "  UNION ALL " +
            "  SELECT DATE(COALESCE(second_review_time, audit_time)) AS date, 0 AS newCount, " +
            "    SUM(CASE WHEN status IN (1, 2) THEN 1 ELSE 0 END) AS approvedCount, " +
            "    SUM(CASE WHEN status = 3 THEN 1 ELSE 0 END) AS blockedCount " +
            "  FROM letters " +
            "  WHERE COALESCE(second_review_time, audit_time) >= #{startDate} " +
            "  GROUP BY DATE(COALESCE(second_review_time, audit_time))" +
            ") t GROUP BY date ORDER BY date")
    List<Map<String, Object>> getTrend(@Param("startDate") LocalDateTime startDate);

    @Select("SELECT " +
            "SUM(CASE WHEN status IN (1, 2, 3) THEN 1 ELSE 0 END) AS completed, " +
            "SUM(CASE WHEN status IN (1, 2) THEN 1 ELSE 0 END) AS approved, " +
            "SUM(CASE WHEN status = 3 THEN 1 ELSE 0 END) AS blocked, " +
            "AVG(CASE WHEN COALESCE(second_review_time, audit_time) IS NOT NULL THEN TIMESTAMPDIFF(SECOND, create_time, COALESCE(second_review_time, audit_time)) ELSE NULL END) AS avgProcessSeconds, " +
            "SUM(CASE WHEN second_review_status IN (1, 2) THEN 1 ELSE 0 END) AS secondReviewTotal, " +
            "SUM(CASE WHEN second_review_status = 1 THEN 1 ELSE 0 END) AS secondReviewApproved " +
            "FROM letters WHERE create_time >= #{startDate} AND create_time <= #{endDate}")
    Map<String, Object> getOverview(@Param("startDate") LocalDateTime startDate,
                                    @Param("endDate") LocalDateTime endDate);
}
