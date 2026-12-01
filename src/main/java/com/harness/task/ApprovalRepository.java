package com.harness.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.List;

/** 审批单表的唯一 SQL 出口 */
@Repository
public class ApprovalRepository {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public ApprovalRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 创建审批单并取回 id */
    public long create(long taskId, String action, String payloadJson) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(
                "INSERT INTO approval(task_id,action,payload_json,status) VALUES(?,?,?,'PENDING')",
                Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, taskId);
            ps.setString(2, action);
            ps.setString(3, payloadJson);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    /** 审批裁决。WHERE status='PENDING' = 防重复审批（乐观锁）；返回 0 = 已被处理过 */
    public int decide(long approvalId, String newStatus) {
        return jdbc.update(
            "UPDATE approval SET status=?, decided_at=NOW() WHERE id=? AND status='PENDING'",
            newStatus, approvalId);
    }

    public String statusOf(long approvalId) {
        List<String> list = jdbc.query(
            "SELECT status FROM approval WHERE id=?", (rs, i) -> rs.getString("status"), approvalId);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 审批列表：联查任务摘要（订单号/售后类型/决策理由），供管理页展示 */
    public List<ApprovalView> listByStatus(String status) {
        return jdbc.query(
            "SELECT a.id AS aid, a.task_id, a.action, a.status, a.created_at, "
          + "t.order_id, t.sale_type, t.context_json "
          + "FROM approval a JOIN after_sale_task t ON a.task_id = t.id "
          + "WHERE a.status = ? ORDER BY a.id DESC",
            (rs, i) -> {
                String reason = "";
                try {
                    JsonNode n = MAPPER.readTree(rs.getString("context_json"));
                    reason = n.path("reason").asText("");
                } catch (Exception ignored) { }   // 历史坏数据不阻断列表
                return new ApprovalView(
                        rs.getLong("aid"),
                        rs.getLong("task_id"),
                        rs.getString("order_id"),
                        rs.getString("sale_type"),
                        rs.getString("action"),
                        rs.getString("status"),
                        reason,
                        String.valueOf(rs.getTimestamp("created_at")));
            }, status);
    }
}
