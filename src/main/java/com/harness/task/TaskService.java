package com.harness.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.harness.harness.AdjudicatorAgent;
import com.harness.harness.Decision;
import com.harness.harness.RiskGate;
import com.harness.statemachine.TaskState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final TaskRepository repo;
    private final ApprovalRepository approvals;
    private final AdjudicatorAgent adjudicator;
    private final RiskGate riskGate;
    private final RefundExecutor refundExecutor;

    public TaskService(TaskRepository repo, ApprovalRepository approvals,
                       AdjudicatorAgent adjudicator, RiskGate riskGate, RefundExecutor refundExecutor) {
        this.repo = repo;
        this.approvals = approvals;
        this.adjudicator = adjudicator;
        this.riskGate = riskGate;
        this.refundExecutor = refundExecutor;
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

        String raw = adjudicator.judge(new AfterSaleTaskView(orderId, userId, saleType, reason));
        Decision decision = Decision.parse(raw);

        transit(id, TaskState.COLLECTING, TaskState.DECIDING, "AGENT", "裁决: " + decision.reason());
        repo.updateContext(id, toJson(decision));
        log.info("[task={}] 决策: {}", id, decision);

        // 风险门控：两个触发源任一命中 → 挂起
        String risk = riskGate.evaluate(decision, saleType);
        if (risk != null) {
            return suspend(id, decision, risk);
        }
        execute(id, decision);
        return id;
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

    /**
     * 客服审批：通过 → 恢复执行；驳回 → 终止。
     * 恢复 = 从数据库重新装载任务和决策（内存里什么都没有）——服务重启过也不影响。
     */
    public String decideApproval(long approvalId, boolean approve, String operator) {
        // 先原子地抢审批权：已被处理过的审批单返回 0，直接拒绝（防两个客服同时点）
        int rows = approvals.decide(approvalId, approve ? "APPROVED" : "REJECTED");
        if (rows == 0) {
            throw new IllegalStateException("审批单 " + approvalId + " 已被处理，status=" + approvals.statusOf(approvalId));
        }

        AfterSaleTask t = repo.findByApprovalId(approvalId);
        if (t == null) throw new IllegalStateException("审批单 " + approvalId + " 没有关联任务");

        if (!approve) {
            transit(t.getId(), TaskState.PENDING_APPROVAL, TaskState.REJECTED, operator, "客服驳回");
            return "已驳回，task=" + t.getId();
        }

        // 从库里的决策 JSON 恢复决策对象——这就是 checkpoint 恢复的全部内容
        Decision d;
        try {
            d = MAPPER.readValue(t.getContextJson(), Decision.class);
        } catch (Exception e) {
            throw new IllegalStateException("任务 " + t.getId() + " 的决策无法解析，不能执行", e);
        }
        transit(t.getId(), TaskState.PENDING_APPROVAL, TaskState.EXECUTING, operator, "客服通过");
        execute(t.getId(), d);
        return "已通过并执行，task=" + t.getId();
    }

    /** 执行决策。前置状态可能是 DECIDING（低风险自动）或 EXECUTING（审批恢复后） */
    private void execute(long id, Decision d) {
        AfterSaleTask t = repo.find(id);
        TaskState current = TaskState.valueOf(t.getState());

        if (Decision.ACTION_REJECT.equals(d.action())) {
            // 拒绝不动资金，直接到终态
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
