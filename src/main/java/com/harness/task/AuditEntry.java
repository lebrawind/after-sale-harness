package com.harness.task;

import java.time.LocalDateTime;

/** 审计轨迹条目：一次状态流转的完整记录。Agent 决策可解释性的物证 */
public record AuditEntry(String fromState, String toState, String operator, String detail, LocalDateTime createdAt) {
}