package com.harness.task;

/** 审批单视图：审批表 + 任务摘要联查结果，供管理页展示 */
public record ApprovalView(
        long approvalId,
        long taskId,
        String orderId,
        String saleType,
        String action,
        String status,
        String reason,
        String createdAt) {
}