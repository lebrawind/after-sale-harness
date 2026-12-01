package com.harness.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.harness.harness.AdjudicatorAgent;
import com.harness.harness.Decision;
import com.harness.harness.RiskGate;
import com.harness.statemachine.TaskState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final TaskRepository repo;
    private final ApprovalRepository approvals;
    private final AdjudicatorAgent adjudicator;
    private final RiskGate riskGate;
    private final RefundExecutor refundExecutor;

    private final int recoveryMaxTasks;

    public TaskService(TaskRepository repo, ApprovalRepository approvals,
                       AdjudicatorAgent adjudicator, RiskGate riskGate, RefundExecutor refundExecutor,
                       @Value("${harness.recovery.max-tasks:5}") int recoveryMaxTasks) {
        this.repo = repo;
        this.approvals = approvals;
        this.adjudicator = adjudicator;
        this.riskGate = riskGate;
        this.refundExecutor = refundExecutor;
        this.recoveryMaxTasks = recoveryMaxTasks;
    }

    /** 受理：建单 → Agent 裁决 → 风险门控 → 低风险自动执行 / 高风险挂起 */
    public long submit(String orderId, String userId, String saleType, String reason) {
        AfterSaleTask t = new AfterSaleTask();
        t.setOrderId(orderId);
        t.setUserId(userId);
        t.setSaleType(saleType);
        t.setReason(reason);
        t.setState(TaskState.RECEIVED.name());
        t.setContextJson("{}");
        long id = repo.create(t);

        transit(id, TaskState.RECEIVED, TaskState.COLLECTING, "SYSTEM", "开始收集信息");
        runAgentAndRoute(id, new AfterSaleTaskView(orderId, userId, saleType, reason));
        return id;
    }

    /**
     * 启动恢复：扫描非终态任务，按状态分流恢复。
     * 关键原则——从检查点恢复而不是重做：DECIDING 直接反解已存决策，不重跑模型（省 token、结论不变）。
     */
    public String recover() {
        List<AfterSaleTask> unfinished = repo.findUnfinished();
        int processed = 0, skipped = 0, failed = 0;
        for (AfterSaleTask t : unfinished) {
            if (processed >= recoveryMaxTasks) { skipped++; continue; }
            try {
                TaskState state = TaskState.valueOf(t.getState());
                switch (state) {
                    case PENDING_APPROVAL -> {
                        log.info("[恢复] task={} 正在等待人工审批，跳过", t.getId());
                        skipped++;
                    }
                    case EXECUTING -> {
                        Decision d = parseOrDefault(t);
                        log.info("[恢复] task={} 执行中断，按幂等键重放执行", t.getId());
                        execute(t.getId(), d);
                        processed++;
                    }
                    case DECIDING -> {
                        Decision d = parseOrDefault(t);
                        log.info("[恢复] task={} 决策已存在（{}），从检查点继续分流", t.getId(), d.action());
                        String risk = riskGate.evaluate(d, t.getSaleType());
                        if (risk != null) suspend(t.getId(), d, risk);
                        else execute(t.getId(), d);
                        processed++;
                    }
                    case RECEIVED, COLLECTING -> {
                        if (TaskState.RECEIVED.name().equals(t.getState())) {
                            transit(t.getId(), TaskState.RECEIVED, TaskState.COLLECTING, "RECOVERY", "启动恢复：重新收集");
                        }
                        log.info("[恢复] task={} 采集中断，重新执行裁决", t.getId());
                        processed++;
                        runAgentAndRoute(t.getId(),
                                new AfterSaleTaskView(t.getOrderId(), t.getUserId(), t.getSaleType(), t.getReason()));
                    }
                    default -> skipped++;
                }
            } catch (Exception e) {
                failed++;
                log.error("[恢复] task={} 恢复失败，保留现场待下次启动", t.getId(), e);
            }
        }
        String summary = "恢复扫描完成：非终态 " + unfinished.size() + " 个，已恢复 " + processed
                + "，跳过 " + skipped + "，失败 " + failed;
        log.info(summary);
        return summary;
    }

    /** 收集完成后的公共尾巴：裁决 → 落决策 → 门控 → 挂起/执行（submit 与恢复共用） */
    private void runAgentAndRoute(long id, AfterSaleTaskView view) {
        String raw = adjudicator.judge(view);
        Decision decision = Decision.parse(raw);
        transit(id, TaskState.COLLECTING, TaskState.DECIDING, "AGENT", "裁决: " + decision.reason());
        repo.updateContext(id, toJson(decision));
        log.info("[task={}] 决策: {}", id, decision);

        String risk = riskGate.evaluate(decision, view.saleType());
        if (risk != null) {
            suspend(id, decision, risk);
        } else {
            execute(id, decision);
        }
    }

    /** 挂起：创建审批单 → 流转 PENDING_APPROVAL → 本次流程到此结束（不等待、不占线程） */
    private long suspend(long id, Decision d, String why) {
        TaskState.check(TaskState.DECIDING, TaskState.PENDING_APPROVAL);   // 先校验，再落库
        AfterSaleTask t = repo.find(id);
        long approvalId = approvals.create(id, d.action(), toJson(d));
        int rows = repo.updateState(id, TaskState.DECIDING.name(), TaskState.PENDING_APPROVAL.name(), t.getContextJson());
        if (rows == 0) throw new IllegalStateException("并发冲突：task=" + id + " 挂起失败");
        repo.setApprovalId(id, approvalId);
        repo.audit(id, "DECIDING", "PENDING_APPROVAL", "SYSTEM", "挂起待审批: " + why);
        log.info("[task={}] 挂起: approval={} 原因={}", id, approvalId, why);
        return id;
    }

    /** 客服审批：通过 → 恢复执行；驳回 → 转人工线下处理 */
    public String decideApproval(long approvalId, boolean approve, String operator) {
        int rows = approvals.decide(approvalId, approve ? "APPROVED" : "REJECTED");
        if (rows == 0) {
            throw new IllegalStateException("审批单 " + approvalId + " 已被处理，status=" + approvals.statusOf(approvalId));
        }

        AfterSaleTask t = repo.findByApprovalId(approvalId);
        if (t == null) throw new IllegalStateException("审批单 " + approvalId + " 没有关联任务");

        if (!approve) {
            transit(t.getId(), TaskState.PENDING_APPROVAL, TaskState.MANUAL, operator, "客服驳回，转线下");
            return "已驳回并转人工，task=" + t.getId();
        }

        Decision d = parseOrDefault(t);
        transit(t.getId(), TaskState.PENDING_APPROVAL, TaskState.EXECUTING, operator, "客服通过");
        execute(t.getId(), d);
        return "已通过并执行，task=" + t.getId();
    }

    /** 执行决策。前置状态可能是 DECIDING（自动/恢复）或 EXECUTING（审批恢复后） */
    private void execute(long id, Decision d) {
        AfterSaleTask t = repo.find(id);
        TaskState current = TaskState.valueOf(t.getState());

        if (Decision.ACTION_REJECT.equals(d.action())) {
            if (current == TaskState.DECIDING) {
                transit(id, TaskState.DECIDING, TaskState.REJECTED, "SYSTEM", "拒绝售后");
            } else {
                transit(id, TaskState.EXECUTING, TaskState.DONE, "SYSTEM", "按审批结论关闭（拒绝）");
            }
            return;
        }

        if (current == TaskState.DECIDING) {
            transit(id, TaskState.DECIDING, TaskState.EXECUTING, "SYSTEM", "低风险自动执行");
        }
        refundExecutor.refund(id, t.getOrderId(), d.refundAmount());
        transit(id, TaskState.EXECUTING, TaskState.DONE, "SYSTEM", "退款完成 amount=" + d.refundAmount());
    }

    public AfterSaleTask find(long id) { return repo.find(id); }

    public List<AuditEntry> auditOf(long id) { return repo.auditOf(id); }

    /** 审批列表（管理页用） */
    public List<ApprovalView> listApprovals(String status) { return approvals.listByStatus(status); }

    /** 决策解析兜底：历史坏数据（如早期 DSML 文本）一律视为不可信 → 转人工，绝不自动执行 */
    private Decision parseOrDefault(AfterSaleTask t) {
        try {
            return MAPPER.readValue(t.getContextJson(), Decision.class);
        } catch (Exception e) {
            log.warn("[task={}] 历史上下文无法解析为决策，按不可信处理", t.getId());
            return Decision.untrusted("历史上下文不可解析");
        }
    }

    /**
     * 状态流转唯一入口。两道防线：
     * ① TaskState.check —— 内存防线，拦编程错误（非法流转）
     * ② updateState 的 WHERE state=? —— 数据库防线，拦并发冲突（乐观锁）
     */
    private void transit(long id, TaskState from, TaskState to, String operator, String detail) {
        TaskState.check(from, to);
        AfterSaleTask t = repo.find(id);
        int rows = repo.updateState(id, from.name(), to.name(), t == null ? "{}" : t.getContextJson());
        if (rows == 0) {
            throw new IllegalStateException("并发冲突：task=" + id + " 期望从 " + from + " 流转，但状态已被修改");
        }
        repo.audit(id, from.name(), to.name(), operator, detail);
    }

    private String toJson(Decision d) {
        try { return MAPPER.writeValueAsString(d); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}