package com.harness.task;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Statement;
import java.util.List;

/** 任务表唯一的 SQL 出口 */
@Repository
public class TaskRepository {

    private final JdbcTemplate jdbc;

    public TaskRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static final RowMapper<AfterSaleTask> MAPPER = (rs, i) -> {
        AfterSaleTask t = new AfterSaleTask();
        t.setId(rs.getLong("id"));
        t.setOrderId(rs.getString("order_id"));
        t.setUserId(rs.getString("user_id"));
        t.setSaleType(rs.getString("sale_type"));
        t.setReason(rs.getString("reason"));
        t.setState(rs.getString("state"));
        t.setContextJson(rs.getString("context_json"));
        long aid = rs.getLong("approval_id");
        t.setApprovalId(rs.wasNull() ? null : aid);
        return t;
    };

    /** 插入并取回自增主键。不用 queryForObject 跑 INSERT——拿生成键的正确姿势是 KeyHolder */
    public long create(AfterSaleTask t) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(
                "INSERT INTO after_sale_task(order_id,user_id,sale_type,reason,state,context_json) VALUES(?,?,?,?,?,?)",
                Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, t.getOrderId());
            ps.setString(2, t.getUserId());
            ps.setString(3, t.getSaleType());
            ps.setString(4, t.getReason());
            ps.setString(5, t.getState());
            ps.setString(6, t.getContextJson());
            return ps;
        }, kh);
        return kh.getKey() == null ? -1 : kh.getKey().longValue();
    }

    public AfterSaleTask find(long id) {
        List<AfterSaleTask> list = jdbc.query(
            "SELECT id,order_id,user_id,sale_type,reason,state,context_json,approval_id FROM after_sale_task WHERE id=?",
            MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 状态流转唯一落库入口：WHERE 带旧状态 = 乐观锁。返回影响行数，0 = 并发冲突 */
    public int updateState(long id, String from, String to, String contextJson) {
        return jdbc.update(
            "UPDATE after_sale_task SET state=?, context_json=? WHERE id=? AND state=?",
            to, contextJson, id, from);
    }

    /** 只更新上下文，不动状态（如采集信息分阶段写入、决策结果写入） */
    public void updateContext(long id, String contextJson) {
        jdbc.update("UPDATE after_sale_task SET context_json=? WHERE id=?", contextJson, id);
    }

    public void setApprovalId(long id, long approvalId) {
        jdbc.update("UPDATE after_sale_task SET approval_id=? WHERE id=?", approvalId, id);
    }

    /** 审批恢复时：由审批单反查任务 */
    public AfterSaleTask findByApprovalId(long approvalId) {
        List<AfterSaleTask> list = jdbc.query(
            "SELECT id,order_id,user_id,sale_type,reason,state,context_json,approval_id FROM after_sale_task WHERE approval_id=?",
            MAPPER, approvalId);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 非终态任务扫描（M3 检查点恢复用：重启后找出停在中间状态的任务） */
    public List<AfterSaleTask> findUnfinished() {
        return jdbc.query(
            "SELECT id,order_id,user_id,sale_type,reason,state,context_json,approval_id FROM after_sale_task "
          + "WHERE state NOT IN ('DONE','REJECTED','MANUAL')", MAPPER);
    }

    /** 审计轨迹：按时间正序返回该任务的全部状态流转记录 */
    public List<AuditEntry> auditOf(long taskId) {
        return jdbc.query(
            "SELECT from_state,to_state,operator,detail,created_at FROM state_audit_log "
          + "WHERE task_id=? ORDER BY id", 
            (rs, i) -> new AuditEntry(
                    rs.getString("from_state"),
                    rs.getString("to_state"),
                    rs.getString("operator"),
                    rs.getString("detail"),
                    rs.getTimestamp("created_at").toLocalDateTime()),
            taskId);
    }

    public void audit(long taskId, String from, String to, String operator, String detail) {
        jdbc.update(
            "INSERT INTO state_audit_log(task_id,from_state,to_state,operator,detail) VALUES(?,?,?,?,?)",
            taskId, from, to, operator, detail);
    }
}
