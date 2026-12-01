package com.harness.task;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.List;

/** 审批单表的唯一 SQL 出口 */
@Repository
public class ApprovalRepository {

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
}
