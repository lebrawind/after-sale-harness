package com.harness.web;

import com.harness.task.AfterSaleTask;
import com.harness.task.ApprovalView;
import com.harness.task.AuditEntry;
import com.harness.task.TaskService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class AfterSaleController {

    private final TaskService service;

    public AfterSaleController(TaskService service) { this.service = service; }

    @PostMapping("/after-sales")
    public String submit(@RequestParam String orderId,
                         @RequestParam String userId,
                         @RequestParam String saleType,
                         @RequestParam String reason) {
        long id = service.submit(orderId, userId, saleType, reason);
        return "受理成功，任务 id=" + id + "，用 GET /after-sales/" + id + " 查看状态与决策";
    }

    @GetMapping("/after-sales/{id}")
    public AfterSaleTask get(@PathVariable long id) {
        return service.find(id);
    }

    /** 审批列表（管理页拉取）：GET /approvals?status=PENDING */
    @GetMapping("/approvals")
    public List<ApprovalView> approvals(@RequestParam(defaultValue = "PENDING") String status) {
        return service.listApprovals(status);
    }

    /** 客服审批：approve=true 执行，false 驳回 */
    @PostMapping("/approvals/{approvalId}/decide")
    public String decide(@PathVariable long approvalId,
                         @RequestParam boolean approve,
                         @RequestParam(defaultValue = "ADMIN") String operator) {
        return service.decideApproval(approvalId, approve, operator);
    }

    /** 审计轨迹：该任务的全部状态流转记录 */
    @GetMapping("/after-sales/{id}/audit")
    public List<AuditEntry> audit(@PathVariable long id) {
        return service.auditOf(id);
    }
}